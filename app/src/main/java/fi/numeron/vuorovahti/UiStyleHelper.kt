package fi.numeron.vuorovahti

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.DrawableCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

object UiStyleHelper {

    const val PREF_TINTED_SHIFTS = "tinted_shift_badges"
    const val PREF_THEME_MODE = "app_theme_mode"
    const val THEME_SYSTEM = "system"
    const val THEME_LIGHT = "light"
    const val THEME_DARK = "dark"
    const val THEME_AMOLED = "amoled"

    fun getThemeMode(context: Context): String {
        val prefs = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
        val saved = prefs.getString(PREF_THEME_MODE, null)?.trim()
        if (saved == THEME_SYSTEM || saved == THEME_LIGHT || saved == THEME_DARK || saved == THEME_AMOLED) {
            return saved
        }
        return if (prefs.getBoolean("amoled_black_theme", false)) THEME_AMOLED else THEME_DARK
    }

    fun isSystemDarkMode(context: Context): Boolean {
        val uiMode = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return uiMode == Configuration.UI_MODE_NIGHT_YES
    }

    fun isLight(context: Context): Boolean {
        return when (getThemeMode(context)) {
            THEME_LIGHT -> true
            THEME_SYSTEM -> !isSystemDarkMode(context)
            else -> false
        }
    }

    fun isAmoled(context: Context): Boolean {
        return getThemeMode(context) == THEME_AMOLED
    }

    fun themeCacheKey(context: Context): String {
        return "${getThemeMode(context)}|${isLight(context)}"
    }

    fun isTintedShifts(context: Context): Boolean {
        return context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
            .getBoolean(PREF_TINTED_SHIFTS, false)
    }

    // === Pinnat ===
    fun bgHex(context: Context): String = when {
        isLight(context) -> "#F4F6FA"
        isAmoled(context) -> "#000000"
        else -> "#0B111A"
    }

    fun barHex(context: Context): String = when {
        isLight(context) -> "#FFFFFF"
        isAmoled(context) -> "#000000"
        else -> "#090E16"
    }

    fun cardHex(context: Context): String = when {
        isLight(context) -> "#FFFFFF"
        isAmoled(context) -> "#0C1017"
        else -> "#141E2C"
    }

    fun cardAltHex(context: Context): String = when {
        isLight(context) -> "#F1F5F9"
        isAmoled(context) -> "#06080C"
        else -> "#0F1722"
    }

    fun headerCellHex(context: Context): String = when {
        isLight(context) -> "#E2E8F0"
        isAmoled(context) -> "#141B26"
        else -> "#1C2838"
    }

    fun weekendHeaderHex(context: Context): String = when {
        isLight(context) -> "#E0ECFF"
        isAmoled(context) -> "#0D141F"
        else -> "#162232"
    }

    fun borderHex(context: Context): String = when {
        isLight(context) -> "#CBD5E1"
        isAmoled(context) -> "#182230"
        else -> "#1E2C3E"
    }

    fun borderStrongHex(context: Context): String = when {
        isLight(context) -> "#94A3B8"
        isAmoled(context) -> "#243142"
        else -> "#2B3C52"
    }

    fun hairlineHex(context: Context): String = when {
        isLight(context) -> "#1A0F172A"
        isAmoled(context) -> "#16FFFFFF"
        else -> "#18FFFFFF"
    }

    fun gridDividerHex(context: Context): String = when {
        isLight(context) -> "#140F172A"
        isAmoled(context) -> "#12FFFFFF"
        else -> "#14FFFFFF"
    }

    fun weekendCellHex(context: Context): String = when {
        isLight(context) -> "#EDF4FF"
        isAmoled(context) -> "#070B11"
        else -> "#111A27"
    }

    fun pastCellHex(context: Context): String = when {
        isLight(context) -> "#F1F5F9"
        isAmoled(context) -> "#030508"
        else -> "#0C131D"
    }

    fun pastWeekendCellHex(context: Context): String = when {
        isLight(context) -> "#E8F0FC"
        isAmoled(context) -> "#05080D"
        else -> "#0E1621"
    }

    fun otherMonthCellHex(context: Context): String = when {
        isLight(context) -> "#E9EEF5"
        isAmoled(context) -> "#020305"
        else -> "#090F17"
    }

    fun weekColHex(context: Context): String = when {
        isLight(context) -> "#F1F5F9"
        isAmoled(context) -> "#05070A"
        else -> "#0D141F"
    }

    fun periodBarStartHex(context: Context): String = when {
        isLight(context) -> "#E0F2FE"
        isAmoled(context) -> "#0E1724"
        else -> "#152336"
    }

    fun periodBarMidHex(context: Context): String = when {
        isLight(context) -> "#E8EEF5"
        isAmoled(context) -> "#080D14"
        else -> "#101A28"
    }

    fun holidayCellHex(context: Context): String = when {
        isLight(context) -> "#FEF2F2"
        isAmoled(context) -> "#160A0E"
        else -> "#1D1520"
    }

    fun todayCellHex(context: Context): String = when {
        isLight(context) -> "#E0F2FE"
        isAmoled(context) -> "#0C1B2E"
        else -> "#14273E"
    }

    fun heroStartHex(context: Context): String = when {
        isLight(context) -> "#FFFFFF"
        isAmoled(context) -> "#111824"
        else -> "#19283D"
    }

    fun heroEndHex(context: Context): String = when {
        isLight(context) -> "#EFF6FF"
        isAmoled(context) -> "#090C12"
        else -> "#121B28"
    }

    // === Tekstit & korostus ===
    fun textPrimaryHex(context: Context): String = if (isLight(context)) "#0F172A" else "#F1F5F9"
    fun textStrongHex(context: Context): String = if (isLight(context)) "#0F172A" else "#FFFFFF"
    fun textSoftHex(context: Context): String = if (isLight(context)) "#1E293B" else "#E2E8F0"
    fun textSecondaryHex(context: Context): String = if (isLight(context)) "#334155" else "#CBD5E1"
    fun textMutedHex(context: Context): String = if (isLight(context)) "#64748B" else "#94A3B8"
    fun textHintHex(context: Context): String = if (isLight(context)) "#94A3B8" else "#64748B"

    fun accentHex(context: Context): String = if (isLight(context)) "#0284C7" else "#38BDF8"
    fun accentSoftHex(context: Context): String = if (isLight(context)) "#0369A1" else "#7DD3FC"
    fun accentAltHex(context: Context): String = if (isLight(context)) "#D97706" else "#F59E0B"

    fun weekendTextHex(context: Context): String = if (isLight(context)) "#2563EB" else "#93C5FD"
    fun holidayTextHex(context: Context): String = if (isLight(context)) "#DC2626" else "#F87171"
    fun holidaySubTextHex(context: Context): String = if (isLight(context)) "#B91C1C" else "#FCA5A5"
    fun otherMonthTextHex(context: Context): String = if (isLight(context)) "#94A3B8" else "#64748B"
    fun otherMonthWeekendTextHex(context: Context): String = if (isLight(context)) "#93B4E8" else "#556B85"
    fun otherMonthHolidayTextHex(context: Context): String = if (isLight(context)) "#DBA0A6" else "#8C4A52"
    fun todayCircleTextHex(context: Context): String = if (isLight(context)) "#FFFFFF" else "#09101A"
    fun sheetHandleHex(context: Context): String = if (isLight(context)) "#260F172A" else "#38FFFFFF"
    fun rippleAccentHex(context: Context): String = if (isLight(context)) "#220284C7" else "#2A38BDF8"

    // === Tilapillerit (Triple: bgHex, borderHex, textHex) ===
    fun positiveColors(context: Context): Triple<String, String, String> =
        if (isLight(context)) Triple("#DCFCE7", "#86EFAC", "#15803D")
        else Triple("#102C24", "#4422C55E", "#4ADE80")

    fun negativeColors(context: Context): Triple<String, String, String> =
        if (isLight(context)) Triple("#FEE2E2", "#FCA5A5", "#B91C1C")
        else Triple("#321820", "#44F87171", "#F87171")

    fun negativeSoftTextHex(context: Context): String =
        if (isLight(context)) "#B91C1C" else "#FCA5A5"

    fun warningColors(context: Context): Triple<String, String, String> =
        if (isLight(context)) Triple("#FEF3C7", "#FCD34D", "#B45309")
        else Triple("#332310", "#55F59E0B", "#FEF3C7")

    fun warningIconHex(context: Context): String =
        if (isLight(context)) "#D97706" else "#FBBF24"

    fun commentColors(context: Context): Triple<String, String, String> =
        if (isLight(context)) Triple("#FEF9C3", "#FACC15", "#854D0E")
        else Triple("#2A2210", "#55F59E0B", "#FDE68A")

    fun requestColors(context: Context): Triple<String, String, String> =
        if (isLight(context)) Triple("#F3E8FF", "#C084FC", "#6B21A8")
        else Triple("#2E1F47", "#668B5CF6", "#EDE9FE")

    fun infoColors(context: Context): Triple<String, String, String> =
        if (isLight(context)) Triple("#E0F2FE", "#7DD3FC", "#0369A1")
        else Triple("#152A44", "#5538BDF8", "#7DD3FC")

    fun positiveTextHex(context: Context): String = if (isLight(context)) "#15803D" else "#4ADE80"
    fun negativeTextHex(context: Context): String = if (isLight(context)) "#DC2626" else "#F87171"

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
            setColor(Color.parseColor(fillHex))
            if (strokeWidthDp > 0) {
                setStroke(dp(context, strokeWidthDp), Color.parseColor(strokeHex))
            }
        }
    }

    fun hairlineBg(
        context: Context,
        fillHex: String,
        radiusDp: Float,
        strokeHex: String? = hairlineHex(context)
    ): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(context, radiusDp)
            setColor(Color.parseColor(fillHex))
            if (!strokeHex.isNullOrEmpty()) {
                setStroke(1, Color.parseColor(strokeHex))
            }
        }
    }

    fun rippleHairlineBg(
        context: Context,
        fillHex: String,
        radiusDp: Float,
        rippleHex: String = rippleAccentHex(context),
        strokeHex: String? = hairlineHex(context)
    ): Drawable {
        val content = hairlineBg(context, fillHex, radiusDp, strokeHex)
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(context, radiusDp)
            setColor(Color.WHITE)
        }
        return RippleDrawable(ColorStateList.valueOf(Color.parseColor(rippleHex)), content, mask)
    }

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
            intArrayOf(Color.parseColor(startHex), Color.parseColor(endHex))
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(context, radiusDp)
            if (!strokeHex.isNullOrEmpty()) {
                setStroke(1, Color.parseColor(strokeHex))
            }
        }
    }

    fun rippleGradientRoundedBg(
        context: Context,
        startHex: String,
        endHex: String,
        radiusDp: Float,
        rippleHex: String = "#44FFFFFF",
        orientation: GradientDrawable.Orientation = GradientDrawable.Orientation.TOP_BOTTOM,
        strokeHex: String? = "#26FFFFFF"
    ): Drawable {
        val content = gradientRoundedBg(context, startHex, endHex, radiusDp, orientation, strokeHex)
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(context, radiusDp)
            setColor(Color.WHITE)
        }
        return RippleDrawable(ColorStateList.valueOf(Color.parseColor(rippleHex)), content, mask)
    }

    fun rippleRoundedBg(
        context: Context,
        fillHex: String,
        strokeHex: String,
        radiusDp: Float,
        rippleHex: String = rippleAccentHex(context),
        strokeWidthDp: Int = 1
    ): Drawable {
        val content = roundedBg(context, fillHex, strokeHex, radiusDp, strokeWidthDp)
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(context, radiusDp)
            setColor(Color.WHITE)
        }
        return RippleDrawable(ColorStateList.valueOf(Color.parseColor(rippleHex)), content, mask)
    }

    fun rippleTransparentBg(
        context: Context,
        radiusDp: Float = 10f,
        rippleHex: String = rippleAccentHex(context)
    ): Drawable {
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(context, radiusDp)
            setColor(Color.WHITE)
        }
        return RippleDrawable(ColorStateList.valueOf(Color.parseColor(rippleHex)), null, mask)
    }

    fun cellBg(
        context: Context,
        fillHex: String,
        strokeHex: String,
        leftAccentHex: String? = null
    ): Drawable {
        val base = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.parseColor(fillHex))
            if (strokeHex.isNotEmpty()) {
                setStroke(1, Color.parseColor(strokeHex))
            }
        }
        if (leftAccentHex == null) return base
        val accent = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.parseColor(leftAccentHex))
        }
        return LayerDrawable(arrayOf(base, accent)).apply {
            setLayerWidth(1, dp(context, 3))
            setLayerGravity(1, Gravity.START or Gravity.FILL_VERTICAL)
        }
    }

    fun rippleCellBg(
        context: Context,
        fillHex: String,
        strokeHex: String,
        rippleHex: String = rippleAccentHex(context)
    ): Drawable {
        val base = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.parseColor(fillHex))
            if (strokeHex.isNotEmpty()) {
                setStroke(1, Color.parseColor(strokeHex))
            }
        }
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.WHITE)
        }
        return RippleDrawable(ColorStateList.valueOf(Color.parseColor(rippleHex)), base, mask)
    }

    fun softCalendarCellBg(
        context: Context,
        fillHex: String,
        rippleHex: String = rippleAccentHex(context)
    ): Drawable {
        val radius = dpF(context, 7f)
        val base = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(Color.parseColor(fillHex))
        }
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(Color.WHITE)
        }
        return RippleDrawable(ColorStateList.valueOf(Color.parseColor(rippleHex)), base, mask)
    }

    fun softPeriodBarBg(
        context: Context,
        fillHex: String,
        leftAccentHex: String
    ): Drawable {
        val radius = dpF(context, 8f)
        val base = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(Color.parseColor(fillHex))
        }
        val accent = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadii = floatArrayOf(radius, radius, 0f, 0f, 0f, 0f, radius, radius)
            setColor(Color.parseColor(leftAccentHex))
        }
        val layered = LayerDrawable(arrayOf(base, accent)).apply {
            setLayerWidth(1, dp(context, 3))
            setLayerGravity(1, Gravity.START or Gravity.FILL_VERTICAL)
        }
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(Color.WHITE)
        }
        return RippleDrawable(ColorStateList.valueOf(Color.parseColor(rippleAccentHex(context))), layered, mask)
    }

    fun shiftBadgeDrawable(context: Context, rgb: Int, radiusDp: Float = 6f): Drawable {
        val r = dpF(context, radiusDp)
        if (!isTintedShifts(context)) {
            return GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = r
                setColor(rgb)
            }
        }
        val light = isLight(context)
        val fillAlpha = when {
            light -> 38
            isAmoled(context) -> 48
            else -> 56
        }
        val strokeAlpha = if (light) 95 else 105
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

    fun shiftBadgeTextColor(context: Context, rgb: Int): Int {
        if (isTintedShifts(context)) {
            return if (isLight(context)) {
                ColorUtils.blendARGB(rgb, Color.parseColor("#0F172A"), 0.58f)
            } else {
                ColorUtils.blendARGB(rgb, Color.WHITE, 0.72f)
            }
        }
        val lum = 0.299 * Color.red(rgb) + 0.587 * Color.green(rgb) + 0.114 * Color.blue(rgb)
        return if (lum > 150.0) Color.parseColor("#0B111A") else Color.WHITE
    }

    fun tintedIconDrawable(context: Context, drawableRes: Int, tintHex: String, sizeDp: Int? = null): Drawable? {
        val raw = ContextCompat.getDrawable(context, drawableRes) ?: return null
        val wrapped = DrawableCompat.wrap(raw.mutate())
        DrawableCompat.setTint(wrapped, Color.parseColor(tintHex))
        if (sizeDp != null) {
            val px = dp(context, sizeDp)
            wrapped.setBounds(0, 0, px, px)
        }
        return wrapped
    }

    fun createTopLoadingBar(context: Context): ProgressBar {
        return ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(Color.parseColor(accentHex(context)))
            visibility = View.INVISIBLE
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

    fun createBottomSheetDialog(context: Context, contentView: View): Dialog {
        val cardBg = cardHex(context)
        val topR = dpF(context, 22f)
        val sheetBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.parseColor(cardBg))
            cornerRadii = floatArrayOf(topR, topR, topR, topR, 0f, 0f, 0f, 0f)
            setStroke(1, Color.parseColor(hairlineHex(context)))
        }

        val sheetRoot = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = sheetBg
            setPadding(0, dp(context, 10), 0, dp(context, 12))
        }

        val handle = View(context).apply {
            background = roundedBg(context, sheetHandleHex(context), "#00000000", 99f, 0)
        }
        sheetRoot.addView(
            handle,
            LinearLayout.LayoutParams(dp(context, 38), dp(context, 4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(context, 8)
            }
        )

        val scroll = ScrollView(context).apply {
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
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

        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(sheetRoot)
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(true)

        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM)
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
            setDimAmount(if (isLight(context)) 0.42f else 0.62f)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        }

        dialog.setOnShowListener {
            sheetRoot.translationY = dp(context, 48).toFloat()
            sheetRoot.alpha = 0.7f
            sheetRoot.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(190L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }

        return dialog
    }

    fun configureSwipeRefresh(srl: SwipeRefreshLayout) {
        srl.setProgressBackgroundColorSchemeColor(Color.parseColor(cardHex(srl.context)))
        srl.setColorSchemeColors(
            Color.parseColor(accentHex(srl.context)),
            Color.parseColor("#16A34A")
        )
    }

    fun formatUpdatedLabel(context: Context, savedAtMs: Long, isCache: Boolean): String {
        if (savedAtMs <= 0L) return ""
        val en = DemoModeHelper.isEnglish(context)
        val zone = ZoneId.systemDefault()
        val dt = Instant.ofEpochMilli(savedAtMs).atZone(zone).toLocalDateTime()
        val timePart = if (dt.toLocalDate() == LocalDate.now()) {
            dt.format(DateTimeFormatter.ofPattern("HH:mm"))
        } else {
            dt.format(DateTimeFormatter.ofPattern("dd.MM. HH:mm"))
        }
        return if (isCache) {
            if (en) "Cached $timePart" else "Välimuisti $timePart"
        } else {
            if (en) "Updated $timePart" else "Päivitetty $timePart"
        }
    }
}
