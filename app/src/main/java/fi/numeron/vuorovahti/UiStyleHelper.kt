package fi.numeron.vuorovahti

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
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
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.widget.EditText
import java.util.concurrent.ConcurrentHashMap

object UiStyleHelper {

    private const val PREFS_NAME = ShiftDomainUtils.PREFS_NAME
    const val PREF_TINTED_SHIFTS = "tinted_shift_badges"
    const val PREF_THEME_MODE = "app_theme_mode"
    const val THEME_SYSTEM = "system"
    const val THEME_LIGHT = "light"
    const val THEME_DARK = "dark"
    const val THEME_AMOLED = "amoled"

    private val colorParseCache = ConcurrentHashMap<String, Int>(64)
    private val FMT_TIME: DateTimeFormatter = ShiftDomainUtils.FMT_TIME

    fun parseColorCached(hex: String): Int =
        colorParseCache[hex] ?: Color.parseColor(hex).also {
            if (colorParseCache.size < 256) colorParseCache[hex] = it
        }
    private val FMT_DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM. HH:mm")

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
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(PREF_THEME_MODE, normalized)
            .apply()
    }

    fun getThemeMode(context: Context): String {
        cachedThemeMode?.let { return it }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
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
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(PREF_TINTED_SHIFTS, false)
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
    fun borderHex(context: Context): String = pickSurface(context, "#B8C7D9", "#2B3B52", "#334763")
    fun hairlineHex(context: Context): String = pickSurface(context, "#280F172A", "#26FFFFFF", "#28FFFFFF")
    fun gridDividerHex(context: Context): String = pickSurface(context, "#1A0F172A", "#1CFFFFFF", "#1EFFFFFF")
    fun weekendCellHex(context: Context): String = pickSurface(context, "#EDF4FF", "#070B11", "#111A27")
    fun pastCellHex(context: Context): String = pickSurface(context, "#F1F5F9", "#030508", "#0C131D")
    fun pastWeekendCellHex(context: Context): String = pickSurface(context, "#E8F0FC", "#05080D", "#0E1621")
    fun otherMonthCellHex(context: Context): String = pickSurface(context, "#E9EEF5", "#020305", "#090F17")
    fun periodBarStartHex(context: Context): String = pickSurface(context, "#E0F2FE", "#0E1724", "#152336")
    fun periodBarMidHex(context: Context): String = pickSurface(context, "#E8EEF5", "#080D14", "#101A28")
    fun holidayCellHex(context: Context): String = pickSurface(context, "#FEF2F2", "#160A0E", "#1D1520")
    fun todayCellHex(context: Context): String = pickSurface(context, "#E0F2FE", "#0C1B2E", "#14273E")
    fun heroStartHex(context: Context): String = pickSurface(context, "#E6F4FE", "#111824", "#19283D")
    fun heroEndHex(context: Context): String = pickSurface(context, "#ECFDF5", "#090C12", "#121B28")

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
    fun holidayTextHex(context: Context): String = if (isLight(context)) "#B84A4A" else "#F87171"
    fun holidaySubTextHex(context: Context): String = if (isLight(context)) "#993A3A" else "#FCA5A5"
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
        if (isLight(context)) Triple("#FEE2E2", "#FCA5A5", "#993A3A")
        else Triple("#321820", "#44F87171", "#F87171")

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
    fun negativeTextHex(context: Context): String = if (isLight(context)) "#B84A4A" else "#F87171"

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
        editText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                update(s?.length ?: 0)
            }
        })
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
        rippleHex: String = "#44FFFFFF",
        orientation: GradientDrawable.Orientation = GradientDrawable.Orientation.TOP_BOTTOM,
        strokeHex: String? = "#26FFFFFF"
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


    fun softCalendarCellBg(
        context: Context,
        fillHex: String,
        rippleHex: String = rippleAccentHex(context)
    ): Drawable {
        val base = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(context, 7f)
            setColor(parseColorCached(fillHex))
        }
        return wrapRipple(context, base, 7f, rippleHex)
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
            background = gradientRoundedBg(
                context = context,
                startHex = "#2090D8",
                endHex = "#1675B5",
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
                            val targetY = height.coerceAtLeast(dp(context, 220)).toFloat()
                            animate()
                                .translationY(targetY)
                                .alpha(0f)
                                .setDuration(155L)
                                .setInterpolator(DecelerateInterpolator())
                                .withEndAction { onDismissRequested() }
                                .start()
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
        val bg = contentRoot.background
        if (bg is LayerDrawable) {
            for (i in 0 until bg.numberOfLayers) {
                val layer = bg.getDrawable(i)
                if (layer is CornerAccentDrawable) {
                    layer.updateAccentRgb(accentRgb)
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

        val dialog = Dialog(context)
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
        val baseBottomPad = dp(context, 12)
        ViewCompat.setOnApplyWindowInsetsListener(sheetRoot) { v, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            v.setPadding(insets.left, 0, insets.right, baseBottomPad + insets.bottom)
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

        sheetRoot.isClickable = true
        val backdrop = FrameLayout(context).apply {
            setOnClickListener {
                if (dialog.isShowing) dialog.dismiss()
            }
            addView(
                sheetRoot,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM
                )
            )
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
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM)
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            @Suppress("DEPRECATION")
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            setDimAmount(dimAmount)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        }

        dialog.setOnShowListener {
            ViewCompat.requestApplyInsets(sheetRoot)
            sheetRoot.translationY = dp(context, 56).toFloat()
            sheetRoot.alpha = 0.75f
            sheetRoot.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(200L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }

        return dialog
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
            ConfirmStyle.DANGER -> "#B84A4A" to "#993A3A"
            ConfirmStyle.WARNING -> "#D97706" to "#B45309"
            ConfirmStyle.ACCENT -> "#2090D8" to "#1675B5"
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

        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val btnNeg = Button(context).apply {
            text = negativeLabel
            isAllCaps = false
            setTextColor(parseColorCached(textSecondaryHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            background = rippleHairlineBg(context, headerCellHex(context), 12f)
            setOnClickListener {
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
}
