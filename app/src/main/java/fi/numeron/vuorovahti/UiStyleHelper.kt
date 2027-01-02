package fi.numeron.vuorovahti

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.provider.Settings
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.DrawableCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.ceil
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import android.text.InputFilter
import android.widget.EditText
import java.util.concurrent.ConcurrentHashMap
import androidx.core.widget.doAfterTextChanged

object UiStyleHelper {

    const val PREF_TINTED_SHIFTS = PrefKeys.TINTED_SHIFT_BADGES
    const val PREF_THEME_MODE = PrefKeys.APP_THEME_MODE
    const val THEME_SYSTEM = "system"
    const val THEME_LIGHT = "light"
    const val THEME_DARK = "dark"
    const val THEME_AMOLED = "amoled"

    private val colorParseCache = ConcurrentHashMap<String, Int>(64)
    private val FMT_TIME: DateTimeFormatter = ShiftDomainUtils.FMT_TIME

    fun parseColorCached(hex: String): Int =
        colorParseCache[hex] ?: Color.parseColor(hex).also {
            if (colorParseCache.size >= 256) colorParseCache.clear()
            colorParseCache[hex] = it
        }
    private val FMT_DATE_TIME: DateTimeFormatter = ShiftDomainUtils.FMT_DATE_TIME_SHORT

    private enum class SurfaceStyle { LIGHT, AMOLED, DARK }

    @Volatile
    private var cachedThemeMode: String? = null

    fun invalidateThemeCache() {
        cachedThemeMode = null
    }

    fun setThemeMode(context: Context, mode: String) {
        val normalized = when (mode.trim()) {
            THEME_LIGHT -> THEME_LIGHT
            THEME_DARK -> THEME_DARK
            THEME_AMOLED -> THEME_AMOLED
            else -> THEME_SYSTEM
        }
        cachedThemeMode = normalized
        context.numeronPrefs()
            .edit()
            .putString(PREF_THEME_MODE, normalized)
            .apply()
    }

    fun getThemeMode(context: Context): String {
        cachedThemeMode?.let { return it }
        val prefs = context.numeronPrefs()
        val saved = prefs.getString(PREF_THEME_MODE, null)?.trim()
        val resolved = if (saved == THEME_SYSTEM || saved == THEME_LIGHT || saved == THEME_DARK || saved == THEME_AMOLED) {
            saved
        } else {
            THEME_SYSTEM
        }
        cachedThemeMode = resolved
        return resolved
    }

    fun isSystemDarkMode(context: Context): Boolean {
        val uiMode = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return uiMode == Configuration.UI_MODE_NIGHT_YES
    }

    private fun resolveSurfaceStyle(context: Context): SurfaceStyle = when (getThemeMode(context)) {
        THEME_LIGHT -> SurfaceStyle.LIGHT
        THEME_AMOLED -> SurfaceStyle.AMOLED
        THEME_SYSTEM -> if (isSystemDarkMode(context)) SurfaceStyle.DARK else SurfaceStyle.LIGHT
        else -> SurfaceStyle.DARK
    }

    fun isLight(context: Context): Boolean = resolveSurfaceStyle(context) == SurfaceStyle.LIGHT

    fun isAmoled(context: Context): Boolean = getThemeMode(context) == THEME_AMOLED

    fun themeCacheKey(context: Context): String {
        val mode = getThemeMode(context)
        val light = (mode == THEME_LIGHT) || (mode == THEME_SYSTEM && !isSystemDarkMode(context))
        return "$mode|$light"
    }

    fun isTintedShifts(context: Context): Boolean {
        return context.numeronPrefs()
            .getBoolean(PREF_TINTED_SHIFTS, true)
    }

    private fun pickSurface(context: Context, light: String, amoled: String, dark: String): String =
        when (resolveSurfaceStyle(context)) {
            SurfaceStyle.LIGHT -> light
            SurfaceStyle.AMOLED -> amoled
            SurfaceStyle.DARK -> dark
        }

    // === Pinnat ===
    fun bgHex(context: Context): String = pickSurface(context, "#E8EEF5", "#000000", "#0B111A")
    fun barHex(context: Context): String = pickSurface(context, "#FFFFFF", "#000000", "#090E16")
    fun cardHex(context: Context): String = pickSurface(context, "#FFFFFF", "#0C1017", "#141E2C")
    fun cardAltHex(context: Context): String = pickSurface(context, "#F1F5F9", "#06080C", "#0F1722")
    fun headerCellHex(context: Context): String = pickSurface(context, "#E2E8F0", "#141B26", "#1C2838")
    fun weekendHeaderHex(context: Context): String = pickSurface(context, "#E0ECFF", "#0D141F", "#162232")
    fun borderHex(context: Context): String = pickSurface(context, "#CDD8E5", "#223044", "#293A50")
    fun hairlineHex(context: Context): String = pickSurface(context, "#1C0F172A", "#1BFFFFFF", "#1EFFFFFF")
    fun gridDividerHex(context: Context): String = pickSurface(context, "#140F172A", "#15FFFFFF", "#17FFFFFF")
    fun weekendCellHex(context: Context): String = pickSurface(context, "#F3F7FD", "#060A10", "#101926")
    fun otherMonthCellHex(context: Context): String = pickSurface(context, "#E9EEF5", "#020305", "#090F17")
    fun periodBarStartHex(context: Context): String = pickSurface(context, "#E2EEF7", "#0E1622", "#152233")
    fun periodBarMidHex(context: Context): String = pickSurface(context, "#E8EEF5", "#080D14", "#101A28")
    fun holidayCellHex(context: Context): String = pickSurface(context, "#F7ECEC", "#160C10", "#1D151C")
    fun todayCellHex(context: Context): String = pickSurface(context, "#DAEBF9", "#0E2136", "#162D47")
    fun heroStartHex(context: Context): String = pickSurface(context, "#E6F0F8", "#101722", "#172436")
    fun heroEndHex(context: Context): String = pickSurface(context, "#EBF3F1", "#090C12", "#111B26")

    // === Tekstit & korostus (hillitty pohjoismainen slate-paletti) ===
    fun textPrimaryHex(context: Context): String = if (isLight(context)) "#0F172A" else "#F1F5F9"
    fun textStrongHex(context: Context): String = if (isLight(context)) "#0F172A" else "#FFFFFF"
    fun textSoftHex(context: Context): String = if (isLight(context)) "#1E293B" else "#E2E8F0"
    fun textSecondaryHex(context: Context): String = if (isLight(context)) "#334155" else "#CBD5E1"
    fun textMutedHex(context: Context): String = if (isLight(context)) "#64748B" else "#94A3B8"
    fun textHintHex(context: Context): String = if (isLight(context)) "#94A3B8" else "#64748B"
    fun onAccentTextHex(): String = "#FFFFFF"
    fun transparentHex(): String = "#00000000"

    fun accentHex(context: Context): String = if (isLight(context)) "#256B9A" else "#5CA4D6"
    fun accentSoftHex(context: Context): String = if (isLight(context)) "#1F5A82" else "#85BBE0"
    fun accentAltHex(context: Context): String = if (isLight(context)) "#A6762C" else "#CFA054"

    fun weekendTextHex(context: Context): String = if (isLight(context)) "#33629C" else "#8EB4DE"
    fun holidayTextHex(context: Context): String = if (isLight(context)) "#9E4B4B" else "#D48A8A"
    fun holidaySubTextHex(context: Context): String = if (isLight(context)) "#8A4141" else "#DEB0B0"
    fun otherMonthTextHex(context: Context): String = if (isLight(context)) "#94A3B8" else "#64748B"
    fun otherMonthWeekendTextHex(context: Context): String = if (isLight(context)) "#93B0D6" else "#556B85"
    fun otherMonthHolidayTextHex(context: Context): String = if (isLight(context)) "#C99DA0" else "#855359"
    fun todayCircleTextHex(context: Context): String = if (isLight(context)) "#FFFFFF" else "#09101A"
    fun sheetHandleHex(context: Context): String = if (isLight(context)) "#260F172A" else "#38FFFFFF"
    fun rippleAccentHex(context: Context): String = if (isLight(context)) "#22256B9A" else "#2A5CA4D6"
    fun whiteRippleHex(): String = "#38FFFFFF"
    fun subtleWhiteStrokeHex(): String = "#26FFFFFF"
    fun positiveRippleHex(context: Context): String = if (isLight(context)) "#262D6F56" else "#3363A689"
    fun negativeRippleHex(context: Context): String = if (isLight(context)) "#269E4B4B" else "#33C47A7A"
    fun neutralRippleHex(context: Context): String = if (isLight(context)) "#2064748B" else "#2294A3B8"

    // === Tilapillerit (Triple: bgHex, borderHex, textHex) ===
    fun positiveColors(context: Context): Triple<String, String, String> =
        if (isLight(context)) Triple("#E4F0EA", "#9CC4B0", "#246148")
        else Triple("#132620", "#445A9E80", "#7AB89B")

    fun negativeColors(context: Context): Triple<String, String, String> =
        if (isLight(context)) Triple("#F5E6E6", "#D4A5A5", "#8F4242")
        else Triple("#2C191E", "#44C47A7A", "#D48A8A")

    fun warningColors(context: Context): Triple<String, String, String> =
        if (isLight(context)) Triple("#F6EFE0", "#D8BE86", "#8F6524")
        else Triple("#2B2214", "#55C79A4B", "#E2C78E")

    fun warningIconHex(context: Context): String =
        if (isLight(context)) "#A6762C" else "#CFA054"

    fun commentColors(context: Context): Triple<String, String, String> =
        if (isLight(context)) Triple("#F5F0DF", "#D6C285", "#785D22")
        else Triple("#272115", "#55C7A552", "#E5D29A")

    fun requestColors(context: Context): Triple<String, String, String> =
        if (isLight(context)) Triple("#EFEAF7", "#BFAEDB", "#5E4785")
        else Triple("#251E36", "#558E74B8", "#CEC0E6")

    fun onAccentColor(): Int = parseColorCached(onAccentTextHex())

    fun ovalBg(colorInt: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(colorInt)
    }

    fun ovalBg(hex: String): GradientDrawable = ovalBg(parseColorCached(hex))

    fun shiftCategoryColors(prefs: android.content.SharedPreferences): Triple<Int, Int, Int> = Triple(
        prefs.getInt(PrefKeys.COLOR_MORNING_RGB, SettingsDialogHelper.DEFAULT_MORNING_RGB),
        prefs.getInt(PrefKeys.COLOR_EVENING_RGB, SettingsDialogHelper.DEFAULT_EVENING_RGB),
        prefs.getInt(PrefKeys.COLOR_NIGHT_RGB, SettingsDialogHelper.DEFAULT_NIGHT_RGB)
    )

    fun shiftCategoryColors(context: Context): Triple<Int, Int, Int> =
        shiftCategoryColors(context.numeronPrefs())

    fun isUrgentDeadline(
        deadlineDate: LocalDate?,
        today: LocalDate = LocalDate.now()
    ): Boolean {
        val active = deadlineDate?.takeIf { !today.isAfter(it) } ?: return false
        return java.time.temporal.ChronoUnit.DAYS.between(today, active) <= 3L
    }

    fun resolveDeadlineBadgeColors(
        context: Context,
        deadlineDate: LocalDate?,
        today: LocalDate = LocalDate.now()
    ): Triple<String, String, String> {
        val active = deadlineDate?.takeIf { !today.isAfter(it) } ?: return infoColors(context)
        if (isUrgentDeadline(active, today)) return warningColors(context)
        val acc = accentHex(context)
        val accColor = parseColorCached(acc)
        val bgHex = String.format(java.util.Locale.US, "#%08X", ColorUtils.setAlphaComponent(accColor, 26))
        val bdHex = String.format(java.util.Locale.US, "#%08X", ColorUtils.setAlphaComponent(accColor, 110))
        return Triple(bgHex, bdHex, acc)
    }

    fun infoColors(context: Context): Triple<String, String, String> =
        if (isLight(context)) Triple("#E4EFF7", "#97BED9", "#225D85")
        else Triple("#162638", "#555CA4D6", "#8DC2E6")

    fun positiveTextHex(context: Context): String = if (isLight(context)) "#246148" else "#7AB89B"
    fun negativeTextHex(context: Context): String = if (isLight(context)) "#9E4B4B" else "#D48A8A"
    fun positiveAccentHex(context: Context): String = if (isLight(context)) "#2D6F56" else "#63A689"
    fun negativeAccentHex(context: Context): String = if (isLight(context)) "#9E4B4B" else "#C97878"
    fun warningAccentHex(context: Context): String = if (isLight(context)) "#A6762C" else "#CFA054"
    fun compensationDotHex(context: Context): String = if (isLight(context)) "#2E786E" else "#5EA398"
    fun commentDotHex(context: Context): String = warningAccentHex(context)
    fun otherLocationBarHex(context: Context): String =
        if (isLight(context)) "#D97706" else "#E8B042"

    // === Pyhäpäivä- ja saavutusmitalien sävyt (1 = Pronssi, 2 = Hopea, 3 = Kulta) ===
    fun medalColors(context: Context, tier: Int): Triple<String, String, String> = when (tier) {
        3 -> if (isLight(context)) Triple("#F7F0DB", "#D9BE72", "#8A6318")
        else Triple("#2C2412", "#55D4AF4E", "#EAD082")
        2 -> if (isLight(context)) Triple("#ECEFF4", "#B6C2D1", "#4A5B70")
        else Triple("#1E2530", "#5594A6BC", "#C6D3E3")
        else -> if (isLight(context)) Triple("#F5EBE4", "#CFA082", "#8C4E27")
        else Triple("#2B1F18", "#55C2855A", "#D99E73")
    }

    fun medalMetalHex(context: Context, tier: Int): String = when (tier) {
        3 -> if (isLight(context)) "#C49222" else "#E3BC54"
        2 -> if (isLight(context)) "#7D8FA3" else "#BAC8D9"
        else -> if (isLight(context)) "#B56E3E" else "#D49263"
    }

    fun finnishFlagBlueHex(context: Context): String =
        if (isLight(context)) "#003580" else "#1E5AA8"

    // === Painikegradientit & semanttiset napit ===
    fun primaryButtonGradient(context: Context): Pair<String, String> =
        if (isLight(context)) "#2B74A6" to "#1E5C87" else "#2F7AA8" to "#225F88"

    fun fabGradient(context: Context): Pair<String, String> =
        if (isLight(context)) "#317DB0" to "#215E8A" else "#3380B2" to "#23628E"

    fun positiveButtonGradient(context: Context): Pair<String, String> =
        if (isLight(context)) "#2D6F56" to "#225944" else "#2E7359" to "#235B46"

    fun negativeButtonGradient(context: Context): Pair<String, String> =
        if (isLight(context)) "#9E4B4B" to "#823B3B" else "#9A4A4A" to "#7E3B3B"

    fun warningButtonGradient(context: Context): Pair<String, String> =
        if (isLight(context)) "#B07D32" to "#8F6324" else "#A8772E" to "#875D21"

    fun primaryButtonBg(context: Context, radiusDp: Float = 12f): Drawable {
        val (s, e) = primaryButtonGradient(context)
        return rippleGradientRoundedBg(context, s, e, radiusDp)
    }

    fun positiveButtonBg(context: Context, radiusDp: Float = 12f): Drawable {
        val (s, e) = positiveButtonGradient(context)
        return rippleGradientRoundedBg(context, s, e, radiusDp)
    }

    fun negativeButtonBg(context: Context, radiusDp: Float = 12f): Drawable {
        val (s, e) = negativeButtonGradient(context)
        return rippleGradientRoundedBg(context, s, e, radiusDp)
    }

    fun warningButtonBg(context: Context, radiusDp: Float = 12f): Drawable {
        val (s, e) = warningButtonGradient(context)
        return rippleGradientRoundedBg(context, s, e, radiusDp)
    }

    fun dangerOutlineButtonBg(context: Context, radiusDp: Float = 12f): Drawable {
        val (negBg, negBd, _) = negativeColors(context)
        return rippleHairlineBg(context, negBg, radiusDp, negativeRippleHex(context), negBd)
    }

    fun fabStrokeHex(context: Context): String = if (isAmoled(context)) "#44FFFFFF" else "#26FFFFFF"
    fun fabSpotShadowHex(context: Context): String = if (isLight(context)) "#66256B9A" else "#99256B9A"
    fun fabAmbientShadowHex(context: Context): String = if (isLight(context)) "#33256B9A" else "#4D256B9A"

    // === Kalenteri-, haku-, lisä- ja bannerivärit ===
    fun allowanceEveningDotHex(context: Context): String = warningAccentHex(context)
    fun allowanceNightDotHex(context: Context): String = if (isLight(context)) "#6D5494" else "#9D84C2"
    fun allowanceSaturdayDotHex(context: Context): String = accentHex(context)
    fun allowanceSundayDotHex(context: Context): String = negativeAccentHex(context)

    fun requestStatusAccentHex(context: Context, statusCode: Int): String = when (statusCode) {
        50 -> positiveAccentHex(context)
        40 -> warningAccentHex(context)
        80 -> negativeAccentHex(context)
        else -> accentHex(context)
    }

    fun vacationBadgeBgHex(context: Context): String = if (isLight(context)) "#2C6E56" else "#27634E"
    fun sickBadgeBgHex(context: Context): String = if (isLight(context)) "#8A4141" else "#7E3A3E"
    fun sickPlannedCellBgHex(context: Context): String = if (isLight(context)) "#F5E6E6" else "#663136"
    fun sickPlannedCellBorderHex(context: Context): String = if (isLight(context)) "#D4A5A5" else "#55C47A7A"
    fun sickSubTextHex(): String = "#E8C5C5"
    fun otherAbsenceBadgeBgHex(context: Context): String = if (isLight(context)) "#475569" else "#364457"
    fun otherAbsenceBadgeFgHex(): String = "#F1F5F9"
    fun darkBadgeTextHex(): String = "#0B111A"

    fun demoBannerHex(context: Context): String = if (isLight(context)) "#9E6E2B" else "#8E6225"
    fun pastFetchBannerHex(context: Context): String = if (isAmoled(context)) "#1F5478" else "#26658E"
    fun activeChipBgHex(context: Context): String = if (isLight(context)) "#256B9A" else "#2A6F9C"
    fun syncActionButtonColors(context: Context): Triple<String, String, String> =
        Triple(activeChipBgHex(context), accentHex(context), onAccentTextHex())
    fun updateBannerButtonColors(context: Context): Triple<String, String, String> =
        Triple(demoBannerHex(context), warningIconHex(context), onAccentTextHex())
    fun notificationStampAccentHex(isEnding: Boolean): String = if (isEnding) "#A85D32" else "#2D6F56"

    // === Kytkimet & värivalitsinpallukat ===
    fun switchThumbOffHex(context: Context): String = if (isLight(context)) "#FFFFFF" else "#94A3B8"
    fun switchTrackOnHex(context: Context): String = if (isLight(context)) "#B8D6EA" else "#23415C"
    fun switchTrackOffHex(context: Context): String = if (isLight(context)) "#CBD5E1" else "#233040"

    fun applySwitchTheme(context: Context, sw: Switch) {
        sw.thumbTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(
                parseColorCached(accentHex(context)),
                parseColorCached(switchThumbOffHex(context))
            )
        )
        sw.trackTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(
                parseColorCached(switchTrackOnHex(context)),
                parseColorCached(switchTrackOffHex(context))
            )
        )
    }
    fun dotActiveStrokeHex(context: Context): String = if (isLight(context)) "#0F172A" else "#FFFFFF"
    fun dotIdleStrokeHex(context: Context): String = if (isLight(context)) "#330F172A" else "#33FFFFFF"
    fun calendarDotStrokeHex(context: Context): String = if (isLight(context)) "#260F172A" else "#33FFFFFF"

    // === Vuosikoosteen kaaviot & PDF-tuloste ===
    fun unitChartPalette(context: Context): IntArray {
        val hexes = if (isLight(context)) {
            arrayOf("#3B6E9C", "#2F7E74", "#B08338", "#755A99", "#A85562", "#56657A")
        } else {
            arrayOf("#5B8FB8", "#4D9B91", "#C79C52", "#957BB8", "#C47480", "#76879C")
        }
        return IntArray(hexes.size) { parseColorCached(hexes[it]) }
    }

    data class PdfPrintColors(
        val title: Int,
        val subtitle: Int,
        val section: Int,
        val body: Int,
        val bold: Int,
        val line: Int,
        val muted: Int,
        val headerBg: Int,
        val accent: Int,
        val accentSoft: Int,
        val onAccent: Int,
        val cardBg: Int,
        val cardBorder: Int,
        val unitPalette: IntArray
    )

    fun pdfPrintColors(): PdfPrintColors = PdfPrintColors(
        title = parseColorCached("#0F172A"),
        subtitle = parseColorCached("#475569"),
        section = parseColorCached("#256B9A"),
        body = parseColorCached("#1E293B"),
        bold = parseColorCached("#0F172A"),
        line = parseColorCached("#DCE5EF"),
        muted = parseColorCached("#64748B"),
        headerBg = parseColorCached("#EEF4FA"),
        accent = parseColorCached("#256B9A"),
        accentSoft = parseColorCached("#E4EFF7"),
        onAccent = parseColorCached("#FFFFFF"),
        cardBg = parseColorCached("#F8FAFC"),
        cardBorder = parseColorCached("#DCE5EF"),
        unitPalette = intArrayOf(
            parseColorCached("#3B6E9C"),
            parseColorCached("#2F7E74"),
            parseColorCached("#B08338"),
            parseColorCached("#755A99"),
            parseColorCached("#A85562"),
            parseColorCached("#56657A")
        )
    )

    fun findHostActivity(context: Context): android.app.Activity? {
        var cur: Context? = context
        var depth = 0
        while (cur != null && depth < 16) {
            if (cur is android.app.Activity) return cur
            cur = (cur as? android.content.ContextWrapper)?.baseContext
            depth++
        }
        return null
    }

    fun dp(context: Context, value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()
    }

    fun dpF(context: Context, value: Float): Float {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value,
            context.resources.displayMetrics
        )
    }

    fun applyTabularNums(tv: TextView) {
        tv.fontFeatureSettings = "tnum"
    }

    fun pickerDialogTheme(context: Context): Int =
        if (isLight(context)) android.R.style.Theme_DeviceDefault_Light_Dialog_Alert
        else android.R.style.Theme_DeviceDefault_Dialog_Alert

    fun createDatePickerDialog(
        context: Context,
        themeResId: Int = pickerDialogTheme(context),
        listener: android.app.DatePickerDialog.OnDateSetListener,
        year: Int,
        month: Int,
        dayOfMonth: Int
    ): android.app.DatePickerDialog =
        android.app.DatePickerDialog(context, themeResId, listener, year, month, dayOfMonth).apply {
            datePicker.firstDayOfWeek = java.util.Calendar.MONDAY
        }

    fun applyCappedTextSize(tv: TextView, spValue: Float, maxFontScale: Float = 1.15f) {
        val fontScale = tv.resources.configuration.fontScale.coerceIn(0.85f, maxFontScale)
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, spValue * fontScale)
    }

    fun attachCharCounter(editText: EditText, counterTv: TextView, maxLength: Int = 255) {
        fun update(len: Int) {
            val rem = (maxLength - len).coerceAtLeast(0)
            counterTv.text = DemoModeHelper.str(editText.context, R.string.chars_left, rem)
        }
        editText.filters = arrayOf(InputFilter.LengthFilter(maxLength))
        update(editText.text?.length ?: 0)
        editText.doAfterTextChanged { s ->
            update(s?.length ?: 0)
        }
    }

    private fun wrapRipple(
        context: Context,
        content: Drawable?,
        radiusDp: Float,
        rippleHex: String
    ): Drawable {
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            if (radiusDp > 0f) cornerRadius = dpF(context, radiusDp)
            setColor(Color.WHITE)
        }
        return RippleDrawable(ColorStateList.valueOf(parseColorCached(rippleHex)), content, mask)
    }

    fun roundedBg(
        context: Context,
        fillHex: String,
        strokeHex: String,
        radiusDp: Float,
        strokeWidthDp: Int = 1
    ): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(context, radiusDp)
            setColor(parseColorCached(fillHex))
            if (strokeWidthDp > 0) {
                setStroke(dp(context, strokeWidthDp), parseColorCached(strokeHex))
            }
        }
    }

    private class CornerAccentDrawable(
        context: Context,
        accentRgb: Int,
        radiusDp: Float,
        strokeDp: Float,
        alphaInt: Int,
        private val topWidthFraction: Float = 0.64f,
        private val maxLeftFadeDp: Float = 66f
    ) : Drawable() {
        private val strokeWidthPx = dpF(context, strokeDp)
        private val cornerRadiusPx = dpF(context, radiusDp)
        private val maxLeftFadePx = dpF(context, maxLeftFadeDp)
        private val alphaClamped = alphaInt.coerceIn(0, 255)
        private var solidColor = Color.argb(
            alphaClamped,
            Color.red(accentRgb),
            Color.green(accentRgb),
            Color.blue(accentRgb)
        )
        private var transparentColor = Color.argb(
            0,
            Color.red(accentRgb),
            Color.green(accentRgb),
            Color.blue(accentRgb)
        )

        fun updateAccentRgb(newAccentRgb: Int) {
            solidColor = Color.argb(
                alphaClamped,
                Color.red(newAccentRgb),
                Color.green(newAccentRgb),
                Color.blue(newAccentRgb)
            )
            transparentColor = Color.argb(
                0,
                Color.red(newAccentRgb),
                Color.green(newAccentRgb),
                Color.blue(newAccentRgb)
            )
            if (!bounds.isEmpty) {
                onBoundsChange(bounds)
            }
            invalidateSelf()
        }

        private val borderPath = Path()
        private val arcRect = RectF()
        private var splitX = 0f

        private val verticalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokeWidthPx
            strokeCap = Paint.Cap.BUTT
            strokeJoin = Paint.Join.ROUND
        }
        private val horizontalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokeWidthPx
            strokeCap = Paint.Cap.BUTT
            strokeJoin = Paint.Join.ROUND
        }

        override fun onBoundsChange(bounds: Rect) {
            super.onBoundsChange(bounds)
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            if (w <= 2f || h <= 2f) return

            val left = bounds.left.toFloat()
            val top = bounds.top.toFloat()
            val half = strokeWidthPx / 2f
            val r = cornerRadiusPx.coerceAtMost(minOf(w, h) / 2f - half).coerceAtLeast(1f)
            val cornerEndX = left + half + r
            val cornerEndY = top + half + r
            splitX = ceil(cornerEndX.toDouble()).toFloat().coerceAtMost(left + w)

            val topEndX = (left + w * topWidthFraction).coerceAtLeast(splitX + 1f)
            val maxBottom = (top + h - half).coerceAtLeast(cornerEndY + 1f)
            val desiredBottom = cornerEndY + minOf((maxBottom - cornerEndY) * 0.72f, maxLeftFadePx)
            val bottomEndY = desiredBottom.coerceAtMost(maxBottom).coerceAtLeast(cornerEndY + 1f)

            borderPath.reset()
            borderPath.moveTo(left + half, bottomEndY)
            borderPath.lineTo(left + half, cornerEndY)
            arcRect.set(left + half, top + half, left + half + 2f * r, top + half + 2f * r)
            borderPath.arcTo(arcRect, 180f, 90f, false)
            borderPath.lineTo(topEndX, top + half)

            verticalPaint.shader = LinearGradient(
                left, cornerEndY,
                left, bottomEndY,
                intArrayOf(solidColor, solidColor, transparentColor),
                floatArrayOf(0f, 0.22f, 1f),
                Shader.TileMode.CLAMP
            )

            horizontalPaint.shader = LinearGradient(
                splitX, top,
                topEndX, top,
                intArrayOf(solidColor, solidColor, transparentColor),
                floatArrayOf(0f, 0.24f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        override fun draw(canvas: Canvas) {
            if (bounds.isEmpty) return
            val saveLeft = canvas.save()
            canvas.clipRect(bounds.left.toFloat(), bounds.top.toFloat(), splitX, bounds.bottom.toFloat())
            canvas.drawPath(borderPath, verticalPaint)
            canvas.restoreToCount(saveLeft)

            if (splitX < bounds.right.toFloat()) {
                val saveTop = canvas.save()
                canvas.clipRect(splitX, bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat())
                canvas.drawPath(borderPath, horizontalPaint)
                canvas.restoreToCount(saveTop)
            }
        }

        override fun setAlpha(alpha: Int) {
            verticalPaint.alpha = alpha
            horizontalPaint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            verticalPaint.colorFilter = colorFilter
            horizontalPaint.colorFilter = colorFilter
        }

        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private fun cardAccentAlpha(context: Context, strong: Boolean): Int =
        when (resolveSurfaceStyle(context)) {
            SurfaceStyle.LIGHT -> if (strong) 125 else 85
            SurfaceStyle.AMOLED -> if (strong) 175 else 120
            SurfaceStyle.DARK -> if (strong) 150 else 102
        }

    fun cardCornerAccentBg(
        context: Context,
        fillHex: String,
        radiusDp: Float = 16f,
        accentHex: String = accentHex(context),
        strong: Boolean = false
    ): Drawable {
        val base = if (isLight(context) && fillHex.equals("#FFFFFF", ignoreCase = true)) {
            gradientRoundedBg(
                context = context,
                startHex = "#FFFFFF",
                endHex = "#F7FAFD",
                radiusDp = radiusDp,
                orientation = GradientDrawable.Orientation.TOP_BOTTOM,
                strokeHex = hairlineHex(context)
            )
        } else {
            hairlineBg(context, fillHex, radiusDp)
        }
        val accent = CornerAccentDrawable(
            context = context,
            accentRgb = parseColorCached(accentHex),
            radiusDp = radiusDp,
            strokeDp = if (strong) 1.35f else 1.15f,
            alphaInt = cardAccentAlpha(context, strong)
        )
        return LayerDrawable(arrayOf(base, accent))
    }

    fun heroCornerAccentBg(
        context: Context,
        startHex: String,
        endHex: String,
        radiusDp: Float = 16f,
        accentHex: String = accentHex(context),
        strong: Boolean = true
    ): Drawable {
        val base = gradientRoundedBg(context, startHex, endHex, radiusDp, GradientDrawable.Orientation.TL_BR)
        val accent = CornerAccentDrawable(
            context = context,
            accentRgb = parseColorCached(accentHex),
            radiusDp = radiusDp,
            strokeDp = 1.4f,
            alphaInt = cardAccentAlpha(context, strong),
            topWidthFraction = 0.72f,
            maxLeftFadeDp = 82f
        )
        return LayerDrawable(arrayOf(base, accent))
    }

    fun rippleCardCornerAccentBg(
        context: Context,
        fillHex: String,
        radiusDp: Float = 16f,
        accentHex: String = accentHex(context),
        strong: Boolean = false,
        rippleHex: String = rippleAccentHex(context)
    ): Drawable = wrapRipple(context, cardCornerAccentBg(context, fillHex, radiusDp, accentHex, strong), radiusDp, rippleHex)

    fun hairlineBg(
        context: Context,
        fillHex: String,
        radiusDp: Float,
        strokeHex: String? = hairlineHex(context)
    ): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(context, radiusDp)
            setColor(parseColorCached(fillHex))
            if (!strokeHex.isNullOrEmpty()) {
                setStroke(dp(context, 1).coerceAtLeast(1), parseColorCached(strokeHex))
            }
        }
    }

    fun rippleHairlineBg(
        context: Context,
        fillHex: String,
        radiusDp: Float,
        rippleHex: String = rippleAccentHex(context),
        strokeHex: String? = hairlineHex(context)
    ): Drawable = wrapRipple(context, hairlineBg(context, fillHex, radiusDp, strokeHex), radiusDp, rippleHex)

    fun gradientRoundedBg(
        context: Context,
        startHex: String,
        endHex: String,
        radiusDp: Float,
        orientation: GradientDrawable.Orientation = GradientDrawable.Orientation.TL_BR,
        strokeHex: String? = hairlineHex(context)
    ): GradientDrawable {
        return GradientDrawable(
            orientation,
            intArrayOf(parseColorCached(startHex), parseColorCached(endHex))
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(context, radiusDp)
            if (!strokeHex.isNullOrEmpty()) {
                setStroke(dp(context, 1).coerceAtLeast(1), parseColorCached(strokeHex))
            }
        }
    }

    fun rippleGradientRoundedBg(
        context: Context,
        startHex: String,
        endHex: String,
        radiusDp: Float,
        rippleHex: String = whiteRippleHex(),
        orientation: GradientDrawable.Orientation = GradientDrawable.Orientation.TOP_BOTTOM,
        strokeHex: String? = subtleWhiteStrokeHex()
    ): Drawable = wrapRipple(
        context,
        gradientRoundedBg(context, startHex, endHex, radiusDp, orientation, strokeHex),
        radiusDp,
        rippleHex
    )

    fun rippleTransparentBg(
        context: Context,
        radiusDp: Float = 10f,
        rippleHex: String = rippleAccentHex(context)
    ): Drawable = wrapRipple(context, null, radiusDp, rippleHex)


    fun withTopAccentBar(
        context: Context,
        baseDrawable: Drawable,
        barHex: String = otherLocationBarHex(context),
        barHeightDp: Float = 3f,
        insetHorizontalDp: Float = 2f,
        insetTopDp: Float = 1f,
        alphaFactor: Float = 1f
    ): Drawable {
        val rawCol = parseColorCached(barHex)
        val alphaInt = (Color.alpha(rawCol) * alphaFactor.coerceIn(0f, 1f)).toInt().coerceIn(0, 255)
        val barDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(context, barHeightDp / 2f)
            setColor(ColorUtils.setAlphaComponent(rawCol, alphaInt))
        }
        return LayerDrawable(arrayOf(baseDrawable, barDrawable)).apply {
            setLayerHeight(1, dp(context, barHeightDp.toInt()).coerceAtLeast(3))
            setLayerGravity(1, Gravity.TOP or Gravity.FILL_HORIZONTAL)
            val hInset = dp(context, insetHorizontalDp.toInt())
            val tInset = dp(context, insetTopDp.toInt())
            setLayerInsetStart(1, hInset)
            setLayerInsetEnd(1, hInset)
            setLayerInsetTop(1, tInset)
        }
    }

    fun softCalendarCellBg(
        context: Context,
        fillHex: String,
        rippleHex: String = rippleAccentHex(context),
        topAccentHex: String? = null,
        topAccentAlpha: Float = 1f,
        strokeHex: String? = null,
        strokeDp: Float = 1.5f,
        fillTintHex: String? = null
    ): Drawable {
        val safeStrokeHex = strokeHex?.takeIf { it.isNotEmpty() }
        val hasStroke = safeStrokeHex != null
        val baseFillColor = parseColorCached(fillHex)
        val resolvedFillColor = if (!fillTintHex.isNullOrEmpty()) {
            ColorUtils.blendARGB(baseFillColor, parseColorCached(fillTintHex), if (isLight(context)) 0.14f else 0.22f)
        } else {
            baseFillColor
        }
        val base = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(context, 7f)
            setColor(resolvedFillColor)
            if (safeStrokeHex != null) {
                setStroke(dpF(context, strokeDp).toInt().coerceAtLeast(2), parseColorCached(safeStrokeHex))
            }
        }
        val content = if (!topAccentHex.isNullOrEmpty()) {
            withTopAccentBar(
                context = context,
                baseDrawable = base,
                barHex = topAccentHex,
                barHeightDp = 3f,
                insetHorizontalDp = if (hasStroke) 3f else 2f,
                insetTopDp = if (hasStroke) 3f else 1f,
                alphaFactor = topAccentAlpha
            )
        } else {
            base
        }
        return wrapRipple(context, content, 7f, rippleHex)
    }

    fun shiftBadgeDrawable(
        context: Context,
        rgb: Int,
        radiusDp: Float = 6f,
        tintedOverride: Boolean? = null
    ): Drawable {
        val r = dpF(context, radiusDp)
        val useTinted = tintedOverride ?: isTintedShifts(context)
        if (!useTinted) {
            return GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = r
                setColor(rgb)
            }
        }
        val surface = resolveSurfaceStyle(context)
        val fillAlpha = when (surface) {
            SurfaceStyle.LIGHT -> 38
            SurfaceStyle.AMOLED -> 48
            SurfaceStyle.DARK -> 56
        }
        val strokeAlpha = if (surface == SurfaceStyle.LIGHT) 95 else 105
        val fillColor = ColorUtils.setAlphaComponent(rgb, fillAlpha)
        val strokeColor = ColorUtils.setAlphaComponent(rgb, strokeAlpha)
        val base = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = r
            setColor(fillColor)
            setStroke(1, strokeColor)
        }
        val accent = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadii = floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
            setColor(rgb)
        }
        return LayerDrawable(arrayOf(base, accent)).apply {
            setLayerWidth(1, dp(context, 3))
            setLayerGravity(1, Gravity.START or Gravity.FILL_VERTICAL)
        }
    }

    fun shiftBadgeTextColor(context: Context, rgb: Int, tintedOverride: Boolean? = null): Int {
        if (tintedOverride ?: isTintedShifts(context)) {
            return if (isLight(context)) {
                ColorUtils.blendARGB(rgb, parseColorCached("#0F172A"), 0.58f)
            } else {
                ColorUtils.blendARGB(rgb, Color.WHITE, 0.72f)
            }
        }
        val lum = 0.299 * Color.red(rgb) + 0.587 * Color.green(rgb) + 0.114 * Color.blue(rgb)
        return if (lum > 150.0) parseColorCached("#0B111A") else Color.WHITE
    }

    fun reasonCodeIconRes(label: String, id: Int = 0): Int {
        val norm = label.trim().lowercase()
        return when {
            norm.contains("laps") || norm.contains("child") || norm.contains("hoitovapaa") -> R.drawable.ic_reason_child_sick
            norm.contains("sair") || norm.contains("sick") || norm.contains("lääk") || norm.contains("medic") || norm.contains("tervey") -> R.drawable.ic_reason_sick
            norm.contains("työasia") || norm.contains("työmatka") || norm.contains("koulut") || norm.contains("kokous") || norm.contains("etä") || norm.contains("business") || norm.contains("errand") || norm.contains("train") -> R.drawable.ic_reason_work_errand
            id == 0 || norm.contains("normaal") || norm.contains("normal") || norm.contains("perus") -> R.drawable.ic_nav_stamp
            else -> R.drawable.ic_nav_stamp
        }
    }

    fun tintedIconDrawable(context: Context, drawableRes: Int, tintHex: String, sizeDp: Int? = null): Drawable? {
        val raw = ContextCompat.getDrawable(context, drawableRes) ?: return null
        val wrapped = DrawableCompat.wrap(raw.mutate())
        DrawableCompat.setTint(wrapped, parseColorCached(tintHex))
        if (sizeDp != null) {
            val px = dp(context, sizeDp)
            wrapped.setBounds(0, 0, px, px)
        }
        return wrapped
    }

    fun createTopLoadingBar(context: Context): ProgressBar {
        return ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(parseColorCached(accentHex(context)))
            visibility = View.INVISIBLE
        }
    }

    private fun getVibrator(context: Context): Vibrator? {
        return try {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator != null && vibrator.hasVibrator()) vibrator else null
        } catch (_: Exception) {
            null
        }
    }

    fun performTickHaptic(view: View, strong: Boolean = false) {
        try {
            val vibrator = getVibrator(view.context) ?: return
            val durationMs = if (strong) 26L else 15L
            val amplitude = if (vibrator.hasAmplitudeControl()) {
                if (strong) 185 else 135
            } else {
                VibrationEffect.DEFAULT_AMPLITUDE
            }
            vibrator.vibrate(VibrationEffect.createOneShot(durationMs, amplitude))
        } catch (_: Exception) {
        }
    }

    fun performStampSuccessHaptic(context: Context) {
        try {
            val vibrator = getVibrator(context) ?: return
            val amplitude = if (vibrator.hasAmplitudeControl()) 210 else VibrationEffect.DEFAULT_AMPLITUDE
            vibrator.vibrate(VibrationEffect.createOneShot(42L, amplitude))
        } catch (_: Exception) {
        }
    }

    fun performStampInfoHaptic(context: Context) {
        try {
            val vibrator = getVibrator(context) ?: return
            val timings = longArrayOf(0L, 32L, 55L, 32L)
            val effect = if (vibrator.hasAmplitudeControl()) {
                VibrationEffect.createWaveform(timings, intArrayOf(0, 160, 0, 160), -1)
            } else {
                VibrationEffect.createWaveform(timings, -1)
            }
            vibrator.vibrate(effect)
        } catch (_: Exception) {
        }
    }

    fun performStampErrorHaptic(context: Context) {
        try {
            val vibrator = getVibrator(context) ?: return
            val timings = longArrayOf(0L, 80L, 65L, 80L, 65L, 120L)
            val effect = if (vibrator.hasAmplitudeControl()) {
                VibrationEffect.createWaveform(timings, intArrayOf(0, 245, 0, 245, 0, 255), -1)
            } else {
                VibrationEffect.createWaveform(timings, -1)
            }
            vibrator.vibrate(effect)
        } catch (_: Exception) {
        }
    }

    fun animateRefreshSpin(view: View) {
        performTickHaptic(view)
        view.animate().cancel()
        val startRot = view.rotation % 360f
        view.rotation = startRot
        view.animate()
            .rotation(startRot + 360f)
            .setDuration(440L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction { view.rotation = 0f }
            .start()
    }

    class SlidingSegmentBar(
        context: Context,
        paddingDp: Int = 3
    ) : FrameLayout(context) {
        private val indicatorView = View(context).apply {
            val (gStart, gEnd) = primaryButtonGradient(context)
            background = gradientRoundedBg(
                context = context,
                startHex = gStart,
                endHex = gEnd,
                radiusDp = 9f,
                orientation = GradientDrawable.Orientation.TOP_BOTTOM,
                strokeHex = null
            )
            visibility = View.INVISIBLE
        }
        private val buttonRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        private val buttons = mutableListOf<Button>()
        private var selectedIndex: Int = 0
        private var isIndicatorPlaced: Boolean = false

        init {
            val pad = dp(context, paddingDp)
            setPadding(pad, pad, pad, pad)
            clipChildren = false
            clipToPadding = false
            addView(
                indicatorView,
                LayoutParams(0, LayoutParams.WRAP_CONTENT, Gravity.START or Gravity.CENTER_VERTICAL)
            )
            addView(
                buttonRow,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            )
            buttonRow.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                val boundsChanged = left != oldLeft || top != oldTop || right != oldRight || bottom != oldBottom
                if (!isIndicatorPlaced || boundsChanged) {
                    positionIndicator(animate = false)
                }
            }
        }

        fun addSegmentButton(btn: Button, heightDp: Int = 34) {
            btn.background = rippleTransparentBg(context, 9f)
            btn.stateListAnimator = null
            btn.elevation = 0f
            buttons.add(btn)
            buttonRow.addView(btn, LinearLayout.LayoutParams(0, dp(context, heightDp), 1f))
            updateButtonTextStyles()
        }

        fun applyTheme(fillHex: String) {
            background = hairlineBg(context, fillHex, 12f)
            updateButtonTextStyles()
        }

        fun setIndicatorColors(startColor: Int, endColor: Int) {
            val bg = indicatorView.background
            if (bg is GradientDrawable) {
                bg.mutate()
                bg.colors = intArrayOf(startColor, endColor)
            } else {
                indicatorView.background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(startColor, endColor)
                ).apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dpF(context, 9f)
                }
            }
        }

        fun selectIndex(index: Int, animate: Boolean = true) {
            if (buttons.isEmpty()) return
            selectedIndex = index.coerceIn(0, buttons.lastIndex)
            updateButtonTextStyles()
            positionIndicator(animate = animate && isIndicatorPlaced && buttonRow.width > 0)
        }

        private fun updateButtonTextStyles() {
            val mutedColor = parseColorCached(textMutedHex(context))
            for (i in buttons.indices) {
                val active = (i == selectedIndex)
                val b = buttons[i]
                b.setTextColor(if (active) Color.WHITE else mutedColor)
                b.setTypeface(b.typeface, if (active) Typeface.BOLD else Typeface.NORMAL)
            }
        }

        private fun positionIndicator(animate: Boolean) {
            val target = buttons.getOrNull(selectedIndex) ?: return
            val w = target.width
            val h = target.height
            if (w <= 0 || h <= 0) return

            val lp = indicatorView.layoutParams as LayoutParams
            if (lp.width != w || lp.height != h) {
                lp.width = w
                lp.height = h
                indicatorView.layoutParams = lp
            }
            if (indicatorView.visibility != View.VISIBLE) {
                indicatorView.visibility = View.VISIBLE
            }
            val targetX = target.left.toFloat()
            indicatorView.animate().cancel()
            if (animate) {
                indicatorView.animate()
                    .translationX(targetX)
                    .setDuration(155L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            } else {
                indicatorView.translationX = targetX
            }
            isIndicatorPlaced = true
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    fun attachPressScale(view: View) {
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().cancel()
                    v.animate().scaleX(0.975f).scaleY(0.975f).setDuration(80L).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().cancel()
                    v.animate().scaleX(1f).scaleY(1f).setDuration(110L).start()
                }
            }
            false
        }
    }

    private class SwipeDismissSheetLayout(
        context: Context,
        private val dragHeaderBottomProvider: () -> Int,
        private val canChildScrollUpProvider: () -> Boolean,
        private val onDismissRequested: () -> Unit
    ) : LinearLayout(context) {
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private val dismissThresholdPx = dp(context, 108).toFloat()
        private var downX = 0f
        private var downY = 0f
        private var dragStartRawY = 0f
        private var startedInDragHeader = false
        private var isDragging = false
        private var isDismissing = false
        private var velocityTracker: VelocityTracker? = null

        fun markDismissing() {
            isDismissing = true
            isDragging = false
            velocityTracker?.recycle()
            velocityTracker = null
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            if (isDismissing) return true
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.x
                    downY = ev.y
                    dragStartRawY = ev.rawY
                    startedInDragHeader = (ev.y <= dragHeaderBottomProvider().toFloat())
                    isDragging = false
                    velocityTracker?.recycle()
                    velocityTracker = VelocityTracker.obtain().apply { addMovement(ev) }
                }
                MotionEvent.ACTION_MOVE -> {
                    velocityTracker?.addMovement(ev)
                    val dx = ev.x - downX
                    val dy = ev.y - downY
                    if (dy > touchSlop && dy > abs(dx) * 1.25f) {
                        if (startedInDragHeader || !canChildScrollUpProvider()) {
                            isDragging = true
                            dragStartRawY = ev.rawY
                            animate().cancel()
                            return true
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isDragging = false
                    velocityTracker?.recycle()
                    velocityTracker = null
                }
            }
            return false
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(ev: MotionEvent): Boolean {
            if (isDismissing) return true
            velocityTracker?.addMovement(ev)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.x
                    downY = ev.y
                    dragStartRawY = ev.rawY
                    startedInDragHeader = (ev.y <= dragHeaderBottomProvider().toFloat())
                    if (velocityTracker == null) {
                        velocityTracker = VelocityTracker.obtain().apply { addMovement(ev) }
                    }
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!isDragging) {
                        val dx = ev.x - downX
                        val dy = ev.y - downY
                        if (dy > touchSlop && dy > abs(dx) * 1.15f && (startedInDragHeader || !canChildScrollUpProvider())) {
                            isDragging = true
                            dragStartRawY = ev.rawY
                            animate().cancel()
                        }
                    }
                    if (isDragging) {
                        val deltaY = (ev.rawY - dragStartRawY).coerceAtLeast(0f)
                        translationY = deltaY
                        val h = height.coerceAtLeast(1).toFloat()
                        alpha = (1f - (deltaY / (h * 1.9f))).coerceIn(0.62f, 1f)
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    var vy = 0f
                    velocityTracker?.let { vt ->
                        vt.computeCurrentVelocity(1000)
                        vy = vt.yVelocity
                        vt.recycle()
                    }
                    velocityTracker = null
                    if (isDragging) {
                        isDragging = false
                        val threshold = minOf(dismissThresholdPx, height * 0.28f).coerceAtLeast(dp(context, 64).toFloat())
                        val shouldDismiss = (translationY > threshold) || (vy > 1100f && translationY > dp(context, 24))
                        if (shouldDismiss) {
                            isDismissing = true
                            if (!areAnimationsEnabled(context)) {
                                alpha = 0f
                                onDismissRequested()
                            } else {
                                val targetY = height.coerceAtLeast(dp(context, 220)).toFloat()
                                animate()
                                    .translationY(targetY)
                                    .alpha(0f)
                                    .setDuration(155L)
                                    .setInterpolator(DecelerateInterpolator())
                                    .withEndAction { onDismissRequested() }
                                    .start()
                            }
                        } else if (!areAnimationsEnabled(context)) {
                            animate().cancel()
                            translationY = 0f
                            alpha = 1f
                        } else {
                            animate()
                                .translationY(0f)
                                .alpha(1f)
                                .setDuration(175L)
                                .setInterpolator(DecelerateInterpolator())
                                .start()
                        }
                    }
                    return true
                }
            }
            return super.onTouchEvent(ev)
        }
    }

    fun updateBottomSheetAccentColor(dialog: Dialog, accentRgb: Int) {
        val contentRoot = dialog.window?.findViewById<ViewGroup>(android.R.id.content)?.getChildAt(0) ?: return
        val candidates = listOfNotNull(
            contentRoot,
            (contentRoot as? ViewGroup)?.getChildAt(0)
        )
        for (target in candidates) {
            val bg = target.background
            if (bg is LayerDrawable) {
                for (i in 0 until bg.numberOfLayers) {
                    val layer = bg.getDrawable(i)
                    if (layer is CornerAccentDrawable) {
                        layer.updateAccentRgb(accentRgb)
                    }
                }
            }
        }
    }

    fun createBottomSheetDialog(
        context: Context,
        contentView: View,
        accentHex: String? = null,
        wrapInScrollView: Boolean = true,
        dragHeaderExtraPx: Int = 0,
        canChildScrollUp: (() -> Boolean)? = null
    ): Dialog {
        val cardBg = cardHex(context)
        val resolvedAccent = accentHex ?: accentHex(context)
        val topR = dpF(context, 22f)
        val sheetBaseBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(parseColorCached(cardBg))
            cornerRadii = floatArrayOf(topR, topR, topR, topR, 0f, 0f, 0f, 0f)
            setStroke(1, parseColorCached(hairlineHex(context)))
        }
        val sheetAccent = CornerAccentDrawable(
            context = context,
            accentRgb = parseColorCached(resolvedAccent),
            radiusDp = 22f,
            strokeDp = 1.4f,
            alphaInt = cardAccentAlpha(context, strong = true),
            topWidthFraction = 0.78f,
            maxLeftFadeDp = 64f
        )
        val sheetBg = LayerDrawable(arrayOf(sheetBaseBg, sheetAccent))

        var sheetRootRef: SwipeDismissSheetLayout? = null
        val dialog = object : Dialog(context) {
            private var isDismissAnimating = false

            override fun dismiss() {
                if (!isShowing) {
                    isDismissAnimating = false
                    super.dismiss()
                    return
                }
                val sheet = sheetRootRef
                val hostAct = findHostActivity(context)
                val hostClosing = hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed)
                if (hostClosing) {
                    sheet?.markDismissing()
                    sheet?.animate()?.cancel()
                    isDismissAnimating = false
                    super.dismiss()
                    return
                }
                if (isDismissAnimating) return
                sheet?.markDismissing()
                if (!areAnimationsEnabled(context) ||
                    sheet == null ||
                    !sheet.isAttachedToWindow ||
                    sheet.height <= 0 ||
                    sheet.alpha <= 0.05f ||
                    sheet.translationY >= sheet.height * 0.85f
                ) {
                    super.dismiss()
                    return
                }
                isDismissAnimating = true
                val targetY = sheet.height.coerceAtLeast(dp(context, 180)).toFloat()
                sheet.animate().cancel()
                sheet.animate()
                    .translationY(targetY)
                    .alpha(0f)
                    .setDuration(145L)
                    .setInterpolator(DecelerateInterpolator())
                    .withEndAction {
                        isDismissAnimating = false
                        try {
                            if (isShowing) super.dismiss()
                        } catch (_: Exception) {
                        }
                    }
                    .start()
            }
        }
        var scrollViewRef: ScrollView? = null
        var handleZoneRef: FrameLayout? = null

        val sheetRoot = SwipeDismissSheetLayout(
            context = context,
            dragHeaderBottomProvider = {
                val baseH = handleZoneRef?.bottom?.takeIf { it > 0 } ?: dp(context, 34)
                baseH + dragHeaderExtraPx.coerceAtLeast(0)
            },
            canChildScrollUpProvider = {
                canChildScrollUp?.invoke() ?: ((scrollViewRef?.scrollY ?: 0) > 0)
            },
            onDismissRequested = {
                if (dialog.isShowing) dialog.dismiss()
            }
        ).apply {
            orientation = LinearLayout.VERTICAL
            background = sheetBg
            setPadding(0, 0, 0, dp(context, 12))
        }
        sheetRootRef = sheetRoot
        val baseBottomPad = dp(context, 12)
        ViewCompat.setOnApplyWindowInsetsListener(sheetRoot) { v, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.ime() or
                    WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(0, 0, 0, baseBottomPad + insets.bottom)
            windowInsets
        }

        val handleZone = FrameLayout(context).apply {
            setPadding(0, dp(context, 11), 0, dp(context, 9))
            isClickable = true
        }
        handleZoneRef = handleZone
        val handle = View(context).apply {
            background = roundedBg(context, sheetHandleHex(context), "#00000000", 99f, 0)
        }
        handleZone.addView(
            handle,
            FrameLayout.LayoutParams(dp(context, 40), dp(context, 4), Gravity.CENTER)
        )
        sheetRoot.addView(
            handleZone,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        if (wrapInScrollView) {
            val scroll = ScrollView(context).apply {
                isFillViewport = false
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            }
            scrollViewRef = scroll
            scroll.addView(
                contentView,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
            sheetRoot.addView(
                scroll,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        } else {
            sheetRoot.addView(
                contentView,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }

        val useCenteredSheet = isWideLandscape(context, 600)
        val sheetWidth = if (useCenteredSheet) dp(context, 560) else FrameLayout.LayoutParams.MATCH_PARENT
        val sheetGravity = if (useCenteredSheet) (Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL) else Gravity.BOTTOM
        sheetRoot.isClickable = true
        val backdrop = FrameLayout(context).apply {
            setOnClickListener {
                if (dialog.isShowing) dialog.dismiss()
            }
            addView(
                sheetRoot,
                FrameLayout.LayoutParams(
                    sheetWidth,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    sheetGravity
                )
            )
        }
        ViewCompat.setOnApplyWindowInsetsListener(backdrop) { v, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(insets.left, 0, insets.right, 0)
            windowInsets
        }

        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(backdrop)
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(true)

        val dimAmount = when (resolveSurfaceStyle(context)) {
            SurfaceStyle.LIGHT -> 0.42f
            SurfaceStyle.AMOLED -> 0.72f
            SurfaceStyle.DARK -> 0.62f
        }
        val isLightSheet = isLight(context)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM)
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            @Suppress("DEPRECATION")
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            WindowInsetsControllerCompat(this, decorView).apply {
                isAppearanceLightNavigationBars = isLightSheet
            }
            setDimAmount(dimAmount)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        }

        dialog.setOnShowListener {
            ViewCompat.requestApplyInsets(sheetRoot)
            sheetRoot.animate().cancel()
            if (areAnimationsEnabled(context)) {
                sheetRoot.translationY = dp(context, 56).toFloat()
                sheetRoot.alpha = 0.75f
                sheetRoot.animate()
                    .translationY(0f)
                    .alpha(1f)
                    .setDuration(200L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            } else {
                sheetRoot.translationY = 0f
                sheetRoot.alpha = 1f
            }
        }

        return dialog
    }

    fun createSheetCloseButton(
        context: Context,
        dialog: Dialog? = null,
        labelRes: Int = R.string.ui_a4b30410,
        bold: Boolean = false,
        onClick: (() -> Unit)? = null
    ): Button = Button(context).apply {
        text = DemoModeHelper.str(context, labelRes)
        isAllCaps = false
        setTextColor(parseColorCached(textMutedHex(context)))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        if (bold) {
            setTypeface(typeface, Typeface.BOLD)
        }
        background = rippleTransparentBg(context, 12f)
        setOnClickListener {
            performTickHaptic(it)
            if (onClick != null) {
                onClick()
            } else {
                dialog?.dismiss()
            }
        }
    }

    fun createSheetNavArrowButton(
        context: Context,
        symbol: String,
        textSizeSp: Float = 13f,
        onClick: (View) -> Unit
    ): Button = Button(context).apply {
        text = symbol
        setTextColor(parseColorCached(textPrimaryHex(context)))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp)
        background = rippleHairlineBg(context, headerCellHex(context), 10f)
        minWidth = 0
        minimumWidth = 0
        minHeight = 0
        minimumHeight = 0
        setPadding(0, 0, 0, 0)
        setOnClickListener(onClick)
    }

    fun configureSwipeRefresh(srl: SwipeRefreshLayout) {
        srl.setProgressBackgroundColorSchemeColor(parseColorCached(cardHex(srl.context)))
        srl.setColorSchemeColors(
            parseColorCached(accentHex(srl.context)),
            parseColorCached("#16A34A")
        )
    }

    fun formatUpdatedLabel(context: Context, savedAtMs: Long, isCache: Boolean): String {
        if (savedAtMs <= 0L) return ""
        val dt = Instant.ofEpochMilli(savedAtMs).atZone(ZoneId.systemDefault()).toLocalDateTime()
        val timePart = if (dt.toLocalDate() == LocalDate.now()) {
            dt.format(FMT_TIME)
        } else {
            dt.format(FMT_DATE_TIME)
        }
        return DemoModeHelper.str(
            context,
            if (isCache) R.string.status_cached_at else R.string.status_updated_at,
            timePart
        )
    }

    enum class ConfirmStyle { ACCENT, WARNING, DANGER }

    fun showConfirmBottomSheet(
        context: Context,
        header: String,
        message: String,
        positiveLabel: String,
        negativeLabel: String = DemoModeHelper.str(context, R.string.ui_10cb154e),
        style: ConfirmStyle = ConfirmStyle.ACCENT,
        cancelable: Boolean = true,
        onPositive: () -> Unit,
        onNegative: (() -> Unit)? = null
    ) {
        val headerColorHex = when (style) {
            ConfirmStyle.DANGER -> negativeTextHex(context)
            ConfirmStyle.WARNING -> warningIconHex(context)
            ConfirmStyle.ACCENT -> accentHex(context)
        }
        val (gradStart, gradEnd) = when (style) {
            ConfirmStyle.DANGER -> negativeButtonGradient(context)
            ConfirmStyle.WARNING -> warningButtonGradient(context)
            ConfirmStyle.ACCENT -> primaryButtonGradient(context)
        }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 20), dp(context, 4), dp(context, 20), dp(context, 8))
        }
        root.addView(
            TextView(context).apply {
                text = header.uppercase()
                setTextColor(parseColorCached(headerColorHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                letterSpacing = 0.06f
            }
        )
        root.addView(
            TextView(context).apply {
                text = message
                setTextColor(parseColorCached(textSoftHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setPadding(0, dp(context, 8), 0, dp(context, 16))
                applyTabularNums(this)
            }
        )

        val dialog = createBottomSheetDialog(context, root)
        if (!cancelable) {
            dialog.setCancelable(false)
            dialog.setCanceledOnTouchOutside(false)
        }

        var actionHandled = false
        dialog.setOnCancelListener {
            if (!actionHandled) {
                actionHandled = true
                onNegative?.invoke()
            }
        }
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val btnNeg = Button(context).apply {
            text = negativeLabel
            isAllCaps = false
            setTextColor(parseColorCached(textSecondaryHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            background = rippleHairlineBg(context, headerCellHex(context), 12f)
            setOnClickListener {
                if (actionHandled) return@setOnClickListener
                actionHandled = true
                dialog.dismiss()
                onNegative?.invoke()
            }
        }
        val btnPos = Button(context).apply {
            text = positiveLabel
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = rippleGradientRoundedBg(context, gradStart, gradEnd, 12f)
            attachPressScale(this)
            setOnClickListener {
                if (actionHandled) return@setOnClickListener
                actionHandled = true
                dialog.dismiss()
                onPositive()
            }
        }
        row.addView(
            btnNeg,
            LinearLayout.LayoutParams(0, dp(context, 44), 1f).apply { marginEnd = dp(context, 8) }
        )
        row.addView(btnPos, LinearLayout.LayoutParams(0, dp(context, 44), 1f))
        root.addView(row)
        dialog.show()
    }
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

    fun navIndicatorBg(context: Context): Drawable {
        val accent = parseColorCached(accentHex(context))
        val fillAlpha = if (isLight(context)) 32 else 40
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(context, 99f)
            setColor(ColorUtils.setAlphaComponent(accent, fillAlpha))
        }
    }

    private enum class CornerBadgeSymbol {
        ADDED_PLUS,
        MODIFIED_ASTERISK,
        BUNDLED_STACK
    }

    /**
     * Piirtää vuoropalkin oikeaan yläkulmaan tyylikkään, vuoron omaa sävyä mukailevan
     * kulmakolmion aidolla läpinäkyvällä erotuskaistalla (clipPath) ja vektori-ikonilla
     * (`+` lisäys, `*` muutos, `=` ketjutettu vuoro).
     */
    private class ShiftBadgeCornerDrawable(
        context: Context,
        private val baseDrawable: Drawable,
        triangleRgb: Int,
        symbolColor: Int,
        private val symbol: CornerBadgeSymbol,
        private val topLeftRadiusPx: Float,
        private val topRightRadiusPx: Float,
        private val bottomRightRadiusPx: Float,
        private val bottomLeftRadiusPx: Float
    ) : Drawable() {

        private val maxTriSizePx = dpF(context, 13f)
        private val gapPx = dpF(context, 1.15f).coerceAtLeast(2f)
        private val symStrokePx = dpF(context, 1.15f).coerceAtLeast(1.6f)
        private val symRadiusMaxPx = dpF(context, 2.15f)

        private val triPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = triangleRgb
        }
        private val symPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = symStrokePx
            strokeCap = Paint.Cap.ROUND
            color = symbolColor
        }

        private val boundsRectF = RectF()
        private val outerBadgePath = Path()
        private val mainBodyClipPath = Path()
        private val trianglePath = Path()
        private var currentTriSize = 0f
        private var currentEffectiveTopRightR = 0f

        private fun rebuildPaths(b: Rect) {
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            if (w <= 0f || h <= 0f) {
                currentTriSize = 0f
                return
            }
            val l = b.left.toFloat()
            val t = b.top.toFloat()
            val r = b.right.toFloat()
            val bot = b.bottom.toFloat()

            val minDim = minOf(w, h)
            val triSize = minOf(maxTriSizePx, minDim * 0.46f).coerceAtLeast(1f)
            currentTriSize = triSize

            val maxR = minDim * 0.5f
            val rTL = topLeftRadiusPx.coerceIn(0f, maxR)
            val rTR = topRightRadiusPx.coerceIn(0f, maxR)
            val rBR = bottomRightRadiusPx.coerceIn(0f, maxR)
            val rBL = bottomLeftRadiusPx.coerceIn(0f, maxR)
            currentEffectiveTopRightR = rTR

            boundsRectF.set(l, t, r, bot)
            outerBadgePath.reset()
            outerBadgePath.addRoundRect(
                boundsRectF,
                floatArrayOf(rTL, rTL, rTR, rTR, rBR, rBR, rBL, rBL),
                Path.Direction.CW
            )

            // Aito läpinäkyvä vinokaista vuoropalkin ja kulmakolmion väliin
            val cutSize = (triSize + gapPx * 1.4142f).coerceAtMost(minDim - 1f)
            mainBodyClipPath.reset()
            mainBodyClipPath.moveTo(l, t)
            mainBodyClipPath.lineTo(r - cutSize, t)
            mainBodyClipPath.lineTo(r, t + cutSize)
            mainBodyClipPath.lineTo(r, bot)
            mainBodyClipPath.lineTo(l, bot)
            mainBodyClipPath.close()

            trianglePath.reset()
            trianglePath.moveTo(r - triSize, t)
            trianglePath.lineTo(r, t)
            trianglePath.lineTo(r, t + triSize)
            trianglePath.close()
        }

        override fun onBoundsChange(bounds: Rect) {
            super.onBoundsChange(bounds)
            baseDrawable.bounds = bounds
            rebuildPaths(bounds)
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            if (currentTriSize <= 0f) {
                baseDrawable.bounds = b
                rebuildPaths(b)
            }
            if (currentTriSize <= 0f) return

            // 1. Vuoropalkin runko leikattuna vinosti (läpinäkyvä erotuskaista jää koskemattomaksi)
            val saveMain = canvas.save()
            canvas.clipPath(mainBodyClipPath)
            baseDrawable.draw(canvas)
            canvas.restoreToCount(saveMain)

            // 2. Kulmakolmio pyöristettynä täsmälleen vuoropalkin ulkokulman mukaan
            val saveTri = canvas.save()
            canvas.clipPath(outerBadgePath)
            canvas.drawPath(trianglePath, triPaint)
            canvas.restoreToCount(saveTri)

            // 3. Optisesti keskitetty vektori-ikoni (+ / * / =) kulmakolmion sisään
            val tri = currentTriSize
            val rTR = currentEffectiveTopRightR
            val centerOffset = maxOf(
                (0.2929f * rTR + 0.5f * tri) * 0.5f,
                tri * 0.293f
            )
            val cx = b.right.toFloat() - centerOffset
            val cy = b.top.toFloat() + centerOffset
            val symR = minOf(symRadiusMaxPx, tri * 0.165f)

            when (symbol) {
                CornerBadgeSymbol.ADDED_PLUS -> {
                    canvas.drawLine(cx - symR, cy, cx + symR, cy, symPaint)
                    canvas.drawLine(cx, cy - symR, cx, cy + symR, symPaint)
                }
                CornerBadgeSymbol.MODIFIED_ASTERISK -> {
                    val dx = symR * 0.866f
                    val dy = symR * 0.5f
                    canvas.drawLine(cx, cy - symR, cx, cy + symR, symPaint)
                    canvas.drawLine(cx - dx, cy - dy, cx + dx, cy + dy, symPaint)
                    canvas.drawLine(cx - dx, cy + dy, cx + dx, cy - dy, symPaint)
                }
                CornerBadgeSymbol.BUNDLED_STACK -> {
                    val halfW = symR * 0.92f
                    val halfGap = symR * 0.52f
                    canvas.drawLine(cx - halfW, cy - halfGap, cx + halfW, cy - halfGap, symPaint)
                    canvas.drawLine(cx - halfW, cy + halfGap, cx + halfW, cy + halfGap, symPaint)
                }
            }
        }

        override fun setAlpha(alpha: Int) {
            baseDrawable.alpha = alpha
            triPaint.alpha = alpha
            symPaint.alpha = alpha
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            baseDrawable.colorFilter = colorFilter
            triPaint.colorFilter = colorFilter
            symPaint.colorFilter = colorFilter
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    fun decorateShiftBadgeDrawable(
        context: Context,
        baseDrawable: Drawable,
        isAdded: Boolean = false,
        isModified: Boolean = false,
        isBundled: Boolean = false,
        shiftRgb: Int = 0,
        topLeftRadiusPx: Float = dpF(context, 6f),
        topRightRadiusPx: Float = dpF(context, 6f),
        bottomRightRadiusPx: Float = topRightRadiusPx,
        bottomLeftRadiusPx: Float = topLeftRadiusPx
    ): Drawable {
        val symbol = when {
            isAdded -> CornerBadgeSymbol.ADDED_PLUS
            isModified -> CornerBadgeSymbol.MODIFIED_ASTERISK
            isBundled -> CornerBadgeSymbol.BUNDLED_STACK
            else -> return baseDrawable
        }
        val light = isLight(context)
        val useTinted = isTintedShifts(context)
        val triangleRgb = if (shiftRgb != 0) {
            when {
                useTinted && !light -> ColorUtils.blendARGB(shiftRgb, Color.WHITE, 0.10f)
                useTinted -> shiftRgb
                !light -> ColorUtils.blendARGB(shiftRgb, Color.WHITE, 0.14f)
                else -> ColorUtils.blendARGB(shiftRgb, Color.BLACK, 0.08f)
            }
        } else {
            parseColorCached(
                when (symbol) {
                    CornerBadgeSymbol.ADDED_PLUS -> positiveAccentHex(context)
                    CornerBadgeSymbol.MODIFIED_ASTERISK -> warningAccentHex(context)
                    CornerBadgeSymbol.BUNDLED_STACK -> accentHex(context)
                }
            )
        }
        val symbolColor = shiftBadgeTextColor(context, triangleRgb, tintedOverride = false)
        return ShiftBadgeCornerDrawable(
            context = context,
            baseDrawable = baseDrawable,
            triangleRgb = triangleRgb,
            symbolColor = symbolColor,
            symbol = symbol,
            topLeftRadiusPx = topLeftRadiusPx,
            topRightRadiusPx = topRightRadiusPx,
            bottomRightRadiusPx = bottomRightRadiusPx,
            bottomLeftRadiusPx = bottomLeftRadiusPx
        )
    }

    fun createMaxHeightScrollView(
        context: Context,
        maxHeightPx: Int,
        content: View? = null,
        dynamicWindowReservePx: Int = 0,
        minDynamicHeightPx: Int = dp(context, 140)
    ): ScrollView {
        val visRect = if (dynamicWindowReservePx > 0) Rect() else null
        return object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val capH = if (visRect != null) {
                    getWindowVisibleDisplayFrame(visRect)
                    val visH = visRect.height().takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
                    val dynMaxH = (visH - dynamicWindowReservePx).coerceAtLeast(minDynamicHeightPx)
                    minOf(maxHeightPx, dynMaxH)
                } else {
                    maxHeightPx
                }
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(capH, MeasureSpec.AT_MOST))
            }
        }.apply {
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            isFillViewport = false
            if (content != null) addView(content)
        }
    }

    fun wrapScrollWithTopEdgeFade(
        context: Context,
        scrollView: ScrollView,
        surfaceHex: String = cardHex(context)
    ): FrameLayout {
        val surfaceCol = parseColorCached(surfaceHex)
        val wrapper = FrameLayout(context)
        wrapper.addView(
            scrollView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        val fadeView = View(context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    ColorUtils.setAlphaComponent(surfaceCol, 225),
                    ColorUtils.setAlphaComponent(surfaceCol, 0)
                )
            )
            alpha = 0f
            isClickable = false
            isFocusable = false
        }
        val dividerView = View(context).apply {
            setBackgroundColor(parseColorCached(hairlineHex(context)))
            alpha = 0f
            isClickable = false
            isFocusable = false
        }
        wrapper.addView(
            fadeView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(context, 14),
                Gravity.TOP
            )
        )
        wrapper.addView(
            dividerView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                1,
                Gravity.TOP
            )
        )
        val fadeDistPx = dpF(context, 18f).coerceAtLeast(1f)
        scrollView.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            val a = (scrollY.toFloat() / fadeDistPx).coerceIn(0f, 1f)
            if (fadeView.alpha != a) {
                fadeView.alpha = a
                dividerView.alpha = a
            }
        }
        return wrapper
    }

    fun addHeroMetricCell(
        parent: LinearLayout,
        valueText: String,
        labelText: String,
        valueColor: Int,
        showDivider: Boolean,
        valueTextSizeSp: Float = 14f,
        singleLineLabel: Boolean = true,
        dividerColor: Int = parseColorCached(hairlineHex(parent.context))
    ) {
        val ctx = parent.context
        val mutedColor = parseColorCached(textMutedHex(ctx))
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        col.addView(
            TextView(ctx).apply {
                text = valueText
                setTextColor(valueColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, valueTextSizeSp)
                setTypeface(typeface, Typeface.BOLD)
                applyTabularNums(this)
            }
        )
        col.addView(
            TextView(ctx).apply {
                text = labelText
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                if (singleLineLabel) maxLines = 1
            }
        )
        parent.addView(
            col,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        if (showDivider) {
            parent.addView(
                View(ctx).apply { setBackgroundColor(dividerColor) },
                LinearLayout.LayoutParams(1, dp(ctx, 22)).apply {
                    gravity = Gravity.CENTER_VERTICAL
                }
            )
        }
    }

    fun addShiftLegendRow(
        parent: LinearLayout,
        dotColor: Int,
        label: String,
        count: Int,
        totalFloat: Float,
        primaryColor: Int,
        secondaryColor: Int
    ) {
        val ctx = parent.context
        val pct = if (totalFloat > 0f) Math.round((count / totalFloat) * 100f) else 0
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(ctx, 3), 0, dp(ctx, 3))
        }
        row.addView(
            View(ctx).apply {
                background = ovalBg(dotColor)
            },
            LinearLayout.LayoutParams(dp(ctx, 9), dp(ctx, 9)).apply {
                marginEnd = dp(ctx, 8)
            }
        )
        row.addView(
            TextView(ctx).apply {
                text = label
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        row.addView(
            TextView(ctx).apply {
                text = "$count ($pct %)"
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTypeface(typeface, Typeface.BOLD)
                applyTabularNums(this)
            }
        )
        parent.addView(
            row,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
    }

    /**
     * Kevyt vaakapyyhkäisyn tunnistava kääre bottom sheeteihin (jaksokortti, vuosikooste).
     * Ei estä pystyskrollausta eikä sheetin alasveto-sulkemista.
     * direction = +1 (pyyhkäisy vasemmalle -> seuraava), -1 (pyyhkäisy oikealle -> edellinen).
     */
    class HorizontalSwipeFrameLayout(
        context: Context,
        private val onSwipe: (direction: Int) -> Boolean
    ) : FrameLayout(context) {
        private var downX = 0f
        private var downY = 0f
        private var tracking = false
        private val minSwipePx = dp(context, 62).toFloat()

        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.x
                    downY = ev.y
                    tracking = true
                }
                MotionEvent.ACTION_CANCEL -> tracking = false
                MotionEvent.ACTION_UP -> {
                    if (tracking) {
                        tracking = false
                        val dx = ev.x - downX
                        val dy = ev.y - downY
                        if (abs(dx) > minSwipePx && abs(dx) > abs(dy) * 1.85f) {
                            val dir = if (dx < 0f) 1 else -1
                            if (onSwipe(dir)) {
                                val cancelEv = MotionEvent.obtain(ev)
                                cancelEv.action = MotionEvent.ACTION_CANCEL
                                super.dispatchTouchEvent(cancelEv)
                                cancelEv.recycle()
                                performTickHaptic(this)
                                return true
                            }
                        }
                    }
                }
            }
            return super.dispatchTouchEvent(ev)
        }
    }

    fun beginSmoothLayoutTransition(container: ViewGroup?, durationMs: Long = 160L) {
        if (container == null || !areAnimationsEnabled(container.context) || !container.isLaidOut) return
        TransitionManager.beginDelayedTransition(
            container,
            AutoTransition().apply { duration = durationMs }
        )
    }

    fun animateFadeIn(view: View, durationMs: Long = 150L) {
        view.animate().cancel()
        if (!areAnimationsEnabled(view.context)) {
            view.alpha = 1f
            return
        }
        view.alpha = 0f
        view.animate()
            .alpha(1f)
            .setDuration(durationMs)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    fun animateHorizontalSlideIn(
        view: View,
        direction: Int,
        distanceDp: Int = 24,
        durationMs: Long = 155L
    ) {
        view.animate().cancel()
        if (direction == 0 || !areAnimationsEnabled(view.context)) {
            view.translationX = 0f
            view.alpha = 1f
            return
        }
        view.translationX = dp(view.context, distanceDp * direction).toFloat()
        view.alpha = 0.65f
        view.animate()
            .translationX(0f)
            .alpha(1f)
            .setDuration(durationMs)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    fun isWideLandscape(context: Context, minWidthDp: Int = 600): Boolean {
        val cfg = context.resources.configuration
        return cfg.orientation == Configuration.ORIENTATION_LANDSCAPE && cfg.screenWidthDp >= minWidthDp
    }

}

internal fun Context.dp(value: Int): Int = UiStyleHelper.dp(this, value)

internal fun View.dp(value: Int): Int = UiStyleHelper.dp(context, value)
