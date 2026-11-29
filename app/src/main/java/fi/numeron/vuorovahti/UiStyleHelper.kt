package fi.numeron.vuorovahti

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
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

    fun isAmoled(context: Context): Boolean {
        return context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
            .getBoolean("amoled_black_theme", false)
    }

    fun isTintedShifts(context: Context): Boolean {
        return context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
            .getBoolean(PREF_TINTED_SHIFTS, false)
    }

    fun bgHex(context: Context): String = if (isAmoled(context)) "#000000" else "#0B111A"
    fun barHex(context: Context): String = if (isAmoled(context)) "#000000" else "#090E16"
    fun cardHex(context: Context): String = if (isAmoled(context)) "#0C1017" else "#141E2C"
    fun cardAltHex(context: Context): String = if (isAmoled(context)) "#06080C" else "#0F1722"
    fun headerCellHex(context: Context): String = if (isAmoled(context)) "#141B26" else "#1C2838"
    fun weekendHeaderHex(context: Context): String = if (isAmoled(context)) "#0D141F" else "#162232"
    fun borderHex(context: Context): String = if (isAmoled(context)) "#182230" else "#1E2C3E"
    fun borderStrongHex(context: Context): String = if (isAmoled(context)) "#243142" else "#2B3C52"
    fun hairlineHex(context: Context): String = if (isAmoled(context)) "#16FFFFFF" else "#18FFFFFF"
    fun gridDividerHex(context: Context): String = if (isAmoled(context)) "#12FFFFFF" else "#14FFFFFF"
    fun weekendCellHex(context: Context): String = if (isAmoled(context)) "#070B11" else "#111A27"
    fun pastCellHex(context: Context): String = if (isAmoled(context)) "#030508" else "#0C131D"
    fun pastWeekendCellHex(context: Context): String = if (isAmoled(context)) "#05080D" else "#0E1621"
    fun otherMonthCellHex(context: Context): String = if (isAmoled(context)) "#020305" else "#090F17"
    fun weekColHex(context: Context): String = if (isAmoled(context)) "#05070A" else "#0D141F"
    fun periodBarStartHex(context: Context): String = if (isAmoled(context)) "#0E1724" else "#152336"
    fun periodBarMidHex(context: Context): String = if (isAmoled(context)) "#080D14" else "#101A28"
    fun holidayCellHex(context: Context): String = if (isAmoled(context)) "#160A0E" else "#1D1520"
    fun todayCellHex(context: Context): String = if (isAmoled(context)) "#0C1B2E" else "#14273E"

    fun heroStartHex(context: Context): String = if (isAmoled(context)) "#111824" else "#19283D"
    fun heroEndHex(context: Context): String = if (isAmoled(context)) "#090C12" else "#121B28"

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
        rippleHex: String = "#2A38BDF8",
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
        rippleHex: String = "#3338BDF8",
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
        rippleHex: String = "#2A38BDF8"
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
        rippleHex: String = "#2638BDF8"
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
        rippleHex: String = "#2638BDF8"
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
        return RippleDrawable(ColorStateList.valueOf(Color.parseColor("#2438BDF8")), layered, mask)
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
        val fillAlpha = if (isAmoled(context)) 48 else 56
        val fillColor = ColorUtils.setAlphaComponent(rgb, fillAlpha)
        val strokeColor = ColorUtils.setAlphaComponent(rgb, 105)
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
            return ColorUtils.blendARGB(rgb, Color.WHITE, 0.72f)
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
            indeterminateTintList = ColorStateList.valueOf(Color.parseColor("#38BDF8"))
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
            background = roundedBg(context, "#38FFFFFF", "#00000000", 99f, 0)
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
                LinearLayout.LayoutParams.WRAP_CONTENT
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
            setDimAmount(0.62f)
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
            Color.parseColor("#38BDF8"),
            Color.parseColor("#22C55E")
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
