package fi.numeron.vuorovahti

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.install.model.UpdateAvailability
import android.graphics.drawable.Drawable
import android.text.InputType
import androidx.core.animation.addListener
import java.util.WeakHashMap

/**
 * Asetusdialogin uudelleenkäytettävät UI-komponentit, animaatiot, vahvistuskortit ja Play-päivitystarkistus.
 * Erotettu SettingsDialogHelper.kt-tiedostosta.
 */
internal data class MinutesControlHandle(
    val getValue: () -> Int,
    val setValue: (Int) -> Unit
)

internal data class ShiftStylePickerHandle(
    val isTinted: () -> Boolean,
    val updatePreviewColor: (Int) -> Unit
)

internal class SettingsUiKit(private val context: Context) {

    val isLight: Boolean = UiStyleHelper.isLight(context)
    val themeBgHex: String = UiStyleHelper.bgHex(context)
    val themeCardHex: String = UiStyleHelper.cardHex(context)
    val themeCardAltHex: String = UiStyleHelper.cardAltHex(context)
    val themeBtnHex: String = UiStyleHelper.headerCellHex(context)
    val themeBorderHex: String = UiStyleHelper.hairlineHex(context)
    val themeTextPrimary: String = UiStyleHelper.textPrimaryHex(context)
    val themeTextSoft: String = UiStyleHelper.textSoftHex(context)
    val themeTextSecondary: String = UiStyleHelper.textSecondaryHex(context)
    val themeTextMuted: String = UiStyleHelper.textMutedHex(context)
    val themeTextHint: String = UiStyleHelper.textHintHex(context)
    val themeAccent: String = UiStyleHelper.accentHex(context)
    val themePosText: String = UiStyleHelper.positiveTextHex(context)
    val themeNegText: String = UiStyleHelper.negativeTextHex(context)
    val themeWarnIcon: String = UiStyleHelper.warningIconHex(context)

    val infoColors: Triple<String, String, String> = UiStyleHelper.infoColors(context)
    val warningColors: Triple<String, String, String> = UiStyleHelper.warningColors(context)
    val negativeColors: Triple<String, String, String> = UiStyleHelper.negativeColors(context)

    val bgColor: Int = UiStyleHelper.parseColorCached(themeBgHex)
    val cardColor: Int = UiStyleHelper.parseColorCached(themeCardHex)
    val borderColor: Int = UiStyleHelper.parseColorCached(themeBorderHex)
    val primaryTextColor: Int = UiStyleHelper.parseColorCached(themeTextPrimary)
    val softTextColor: Int = UiStyleHelper.parseColorCached(themeTextSoft)
    val secondaryTextColor: Int = UiStyleHelper.parseColorCached(themeTextSecondary)
    val mutedTextColor: Int = UiStyleHelper.parseColorCached(themeTextMuted)
    val hintTextColor: Int = UiStyleHelper.parseColorCached(themeTextHint)
    val accentColor: Int = UiStyleHelper.parseColorCached(themeAccent)
    val posTextColor: Int = UiStyleHelper.parseColorCached(themePosText)
    val negTextColor: Int = UiStyleHelper.parseColorCached(themeNegText)
    val warnIconColor: Int = UiStyleHelper.parseColorCached(themeWarnIcon)

    private val collapsibleAnimators = WeakHashMap<View, ValueAnimator>()

    fun dp(v: Int): Int = context.dp(v)

    fun cancelAllAnimations() {
        collapsibleAnimators.values.toList().forEach { it.cancel() }
        collapsibleAnimators.clear()
    }

    fun makeCardBg(
        fillHex: String = themeCardHex,
        strokeHex: String = themeBorderHex,
        radiusDp: Int = 14
    ): GradientDrawable = GradientDrawable().apply {
        setColor(UiStyleHelper.parseColorCached(fillHex))
        setStroke(1, UiStyleHelper.parseColorCached(strokeHex))
        cornerRadius = dp(radiusDp).toFloat()
    }

    fun createCollapsibleContainer(initialVisible: Boolean): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = true
            clipToPadding = true
            visibility = if (initialVisible) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

    fun animateCollapsibleSection(container: View, expand: Boolean) {
        collapsibleAnimators.remove(container)?.cancel()
        val lp = container.layoutParams ?: return
        if (expand) {
            if (container.visibility == View.VISIBLE && lp.height == ViewGroup.LayoutParams.WRAP_CONTENT) {
                container.alpha = 1f
                return
            }
            val parentView = container.parent as? View
            val availW = if (parentView != null && parentView.width > 0) {
                (parentView.width - parentView.paddingLeft - parentView.paddingRight).coerceAtLeast(1)
            } else {
                0
            }
            if (availW <= 0) {
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                container.layoutParams = lp
                container.alpha = 1f
                container.visibility = View.VISIBLE
                return
            }
            val startH = if (container.visibility == View.VISIBLE) container.height.coerceAtLeast(0) else 0
            val startAlpha = if (container.visibility == View.VISIBLE) container.alpha else 0f
            container.measure(
                View.MeasureSpec.makeMeasureSpec(availW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            val targetH = container.measuredHeight.coerceAtLeast(1)
            lp.height = startH
            container.layoutParams = lp
            container.alpha = startAlpha
            container.visibility = View.VISIBLE

            var cancelled = false
            val anim = ValueAnimator.ofInt(startH, targetH).apply {
                duration = 210L
                interpolator = DecelerateInterpolator()
                addUpdateListener { va ->
                    lp.height = va.animatedValue as Int
                    container.layoutParams = lp
                    container.alpha = startAlpha + (1f - startAlpha) * va.animatedFraction
                }
                addListener(
                    onCancel = { cancelled = true },
                    onEnd = {
                        collapsibleAnimators.remove(container)
                        if (!cancelled) {
                            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                            container.layoutParams = lp
                            container.alpha = 1f
                        }
                    }
                )
            }
            collapsibleAnimators[container] = anim
            anim.start()
        } else {
            container.clearFocus()
            if (container.visibility == View.GONE) return
            val startH = container.height
            if (startH <= 0) {
                container.visibility = View.GONE
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                container.layoutParams = lp
                container.alpha = 1f
                return
            }
            val startAlpha = container.alpha
            var cancelled = false
            val anim = ValueAnimator.ofInt(startH, 0).apply {
                duration = 190L
                interpolator = DecelerateInterpolator()
                addUpdateListener { va ->
                    lp.height = va.animatedValue as Int
                    container.layoutParams = lp
                    container.alpha = startAlpha * (1f - va.animatedFraction)
                }
                addListener(
                    onCancel = { cancelled = true },
                    onEnd = {
                        collapsibleAnimators.remove(container)
                        if (!cancelled) {
                            container.visibility = View.GONE
                            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                            container.layoutParams = lp
                            container.alpha = 1f
                        }
                    }
                )
            }
            collapsibleAnimators[container] = anim
            anim.start()
        }
    }

    fun createSectionCard(
        parentSection: LinearLayout,
        title: String,
        cardAccentHex: String = themeAccent,
        strongAccent: Boolean = false
    ): LinearLayout {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = themeCardHex,
                radiusDp = 16f,
                accentHex = cardAccentHex,
                strong = strongAccent
            )
            setPadding(dp(16), dp(14), dp(16), dp(16))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(12)
            }
        }
        val sectionHeader = TextView(context).apply {
            text = title.uppercase()
            textSize = 11f
            letterSpacing = 0.06f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(accentColor)
            setPadding(0, 0, 0, dp(8))
        }
        card.addView(sectionHeader)
        parentSection.addView(card)
        return card
    }

    fun createLabel(text: String): TextView = TextView(context).apply {
        this.text = text
        textSize = 12.5f
        setTextColor(secondaryTextColor)
        setPadding(dp(2), dp(10), 0, dp(5))
    }

    fun styleEditText(et: EditText) {
        et.background = makeCardBg(themeCardAltHex, themeBorderHex, 12)
        et.setTextColor(primaryTextColor)
        et.setHintTextColor(hintTextColor)
        et.setPadding(dp(12), dp(10), dp(12), dp(10))
        et.textSize = 14f
    }

    fun styleButton(
        btn: Button,
        bgHex: String = themeBtnHex,
        strokeHex: String = themeBorderHex,
        textHex: String = themeTextPrimary
    ) {
        btn.background = UiStyleHelper.rippleHairlineBg(context, bgHex, 12f, strokeHex = strokeHex)
        btn.setTextColor(UiStyleHelper.parseColorCached(textHex))
        btn.isAllCaps = false
        btn.textSize = 14f
        btn.setTypeface(btn.typeface, Typeface.BOLD)
        btn.setPadding(dp(14), dp(11), dp(14), dp(11))
        btn.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(10)
        }
    }

    fun createToggleRow(
        parent: LinearLayout,
        title: String,
        subtitle: String,
        initialChecked: Boolean,
        onToggle: ((Boolean) -> Unit)? = null
    ): Switch {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makeCardBg(themeCardAltHex, themeBorderHex, 12)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
                bottomMargin = dp(4)
            }
        }

        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10)
            }
        }
        textCol.addView(TextView(context).apply {
            text = title
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(primaryTextColor)
        })
        textCol.addView(TextView(context).apply {
            text = subtitle
            textSize = 12f
            setTextColor(mutedTextColor)
            setPadding(0, dp(2), 0, 0)
        })

        val sw = Switch(context).apply {
            isChecked = initialChecked
            UiStyleHelper.applySwitchTheme(context, this)
            setOnCheckedChangeListener { swView, checked ->
                UiStyleHelper.performTickHaptic(swView)
                onToggle?.invoke(checked)
            }
        }

        row.setOnClickListener { sw.isChecked = !sw.isChecked }
        row.addView(textCol)
        row.addView(sw)
        parent.addView(row)
        return sw
    }

    fun addStatusRow(
        parent: LinearLayout,
        title: String,
        value: String,
        subValue: String? = null
    ): Pair<TextView, TextView> {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = makeCardBg(themeCardAltHex, themeBorderHex, 12)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8)
            }
        }
        box.addView(TextView(context).apply {
            text = title
            textSize = 11f
            setTextColor(mutedTextColor)
        })
        val valueTv = TextView(context).apply {
            text = value
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(primaryTextColor)
            setPadding(0, dp(2), 0, 0)
            UiStyleHelper.applyTabularNums(this)
        }
        box.addView(valueTv)
        val subTv = TextView(context).apply {
            text = subValue ?: ""
            textSize = 12f
            setTextColor(accentColor)
            setPadding(0, dp(2), 0, 0)
            visibility = if (!subValue.isNullOrEmpty()) View.VISIBLE else View.GONE
        }
        box.addView(subTv)
        parent.addView(box)
        return Pair(valueTv, subTv)
    }

    fun addColorDotPicker(
        parent: LinearLayout,
        titlePrefix: String,
        localizedColors: List<ShiftColorChoice>,
        initialRgb: Int,
        onPicked: (Int) -> Unit
    ): (Int) -> Unit {
        val dotActiveStrokeColor = UiStyleHelper.parseColorCached(UiStyleHelper.dotActiveStrokeHex(context))
        val dotIdleStrokeColor = UiStyleHelper.parseColorCached(UiStyleHelper.dotIdleStrokeHex(context))
        var currentRgb = initialRgb
        val nameOf: (Int) -> String = { rgb ->
            localizedColors.firstOrNull { it.rgb == rgb }?.toString() ?: ""
        }
        val lbl = TextView(context).apply {
            text = "$titlePrefix  •  ${nameOf(currentRgb)}"
            textSize = 12.5f
            setTextColor(secondaryTextColor)
            setPadding(dp(2), dp(8), 0, dp(6))
        }
        parent.addView(lbl)

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(2), dp(2), dp(4))
        }
        val dotViews = mutableListOf<Pair<Int, View>>()

        fun refreshDots(animate: Boolean = false) {
            lbl.text = "$titlePrefix  •  ${nameOf(currentRgb)}"
            for ((rgb, v) in dotViews) {
                val active = (rgb == currentRgb)
                v.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(rgb)
                    if (active) {
                        setStroke(dp(3), dotActiveStrokeColor)
                    } else {
                        setStroke(1, dotIdleStrokeColor)
                    }
                }
                val targetScale = if (active) 1.12f else 1f
                if (animate) {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(targetScale)
                        .scaleY(targetScale)
                        .setDuration(135L)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                } else {
                    v.scaleX = targetScale
                    v.scaleY = targetScale
                }
            }
        }

        for (choice in localizedColors) {
            val dot = View(context).apply {
                contentDescription = choice.toString()
                setOnClickListener {
                    if (currentRgb != choice.rgb) {
                        UiStyleHelper.performTickHaptic(it)
                        currentRgb = choice.rgb
                        onPicked(choice.rgb)
                        refreshDots(animate = true)
                    }
                }
            }
            dotViews.add(choice.rgb to dot)
            row.addView(
                dot,
                LinearLayout.LayoutParams(dp(30), dp(30)).apply {
                    marginEnd = dp(9)
                }
            )
        }
        refreshDots(animate = false)

        val hScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            isHorizontalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(24))
            addView(row)
        }
        parent.addView(
            hScroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        return { newRgb ->
            if (currentRgb != newRgb) {
                currentRgb = newRgb
                refreshDots(animate = true)
            }
        }
    }

    fun createCalendarColorDotDrawable(calColor: Int, sizeDp: Int = 10): Drawable {
        val px = dp(sizeDp)
        val resolved = if (calColor != 0) (calColor or (0xFF shl 24)) else accentColor
        val stroke = UiStyleHelper.parseColorCached(UiStyleHelper.calendarDotStrokeHex(context))
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(resolved)
            setStroke(1, stroke)
            setSize(px, px)
            setBounds(0, 0, px, px)
        }
    }

    fun createShiftStylePicker(
        parent: LinearLayout,
        initialTinted: Boolean,
        initialPreviewRgb: Int
    ): ShiftStylePickerHandle {
        var selectedTinted = initialTinted
        var previewRgb = initialPreviewRgb
        val (infoBg, infoBd, _) = infoColors

        parent.addView(createLabel(DemoModeHelper.str(context, R.string.settings_style_label)))

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(2)
                bottomMargin = dp(4)
            }
        }

        val sampleTime = "07:00–15:00"
        lateinit var solidCard: LinearLayout
        lateinit var tintedCard: LinearLayout
        lateinit var solidBadge: TextView
        lateinit var tintedBadge: TextView
        lateinit var solidLbl: TextView
        lateinit var tintedLbl: TextView

        fun refreshStyleCards() {
            solidBadge.background = UiStyleHelper.shiftBadgeDrawable(context, previewRgb, 7f, tintedOverride = false)
            solidBadge.setTextColor(UiStyleHelper.shiftBadgeTextColor(context, previewRgb, tintedOverride = false))
            tintedBadge.background = UiStyleHelper.shiftBadgeDrawable(context, previewRgb, 7f, tintedOverride = true)
            tintedBadge.setTextColor(UiStyleHelper.shiftBadgeTextColor(context, previewRgb, tintedOverride = true))

            solidCard.background = if (!selectedTinted) {
                UiStyleHelper.rippleHairlineBg(context, infoBg, 12f, strokeHex = infoBd)
            } else {
                UiStyleHelper.rippleHairlineBg(context, themeCardAltHex, 12f, strokeHex = themeBorderHex)
            }
            tintedCard.background = if (selectedTinted) {
                UiStyleHelper.rippleHairlineBg(context, infoBg, 12f, strokeHex = infoBd)
            } else {
                UiStyleHelper.rippleHairlineBg(context, themeCardAltHex, 12f, strokeHex = themeBorderHex)
            }

            solidLbl.setTextColor(if (!selectedTinted) primaryTextColor else mutedTextColor)
            solidLbl.setTypeface(solidLbl.typeface, if (!selectedTinted) Typeface.BOLD else Typeface.NORMAL)
            tintedLbl.setTextColor(if (selectedTinted) primaryTextColor else mutedTextColor)
            tintedLbl.setTypeface(tintedLbl.typeface, if (selectedTinted) Typeface.BOLD else Typeface.NORMAL)
        }

        fun makePreviewOption(tintedOption: Boolean, labelText: String): Triple<LinearLayout, TextView, TextView> {
            val box = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(10), dp(10), dp(10), dp(10))
                setOnClickListener {
                    if (selectedTinted != tintedOption) {
                        UiStyleHelper.performTickHaptic(it)
                        selectedTinted = tintedOption
                        refreshStyleCards()
                    }
                }
            }
            val badge = TextView(context).apply {
                text = sampleTime
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                UiStyleHelper.applyTabularNums(this)
            }
            box.addView(
                badge,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            val lbl = TextView(context).apply {
                text = labelText
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(0, dp(7), 0, 0)
            }
            box.addView(lbl)
            return Triple(box, badge, lbl)
        }

        val (sCard, sBadge, sLbl) = makePreviewOption(false, DemoModeHelper.str(context, R.string.settings_style_solid))
        val (tCard, tBadge, tLbl) = makePreviewOption(true, DemoModeHelper.str(context, R.string.settings_style_tinted))
        solidCard = sCard
        solidBadge = sBadge
        solidLbl = sLbl
        tintedCard = tCard
        tintedBadge = tBadge
        tintedLbl = tLbl

        row.addView(
            solidCard,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
        )
        row.addView(
            tintedCard,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        refreshStyleCards()
        parent.addView(row)

        return ShiftStylePickerHandle(
            isTinted = { selectedTinted },
            updatePreviewColor = { newRgb ->
                previewRgb = newRgb
                refreshStyleCards()
            }
        )
    }

    fun createMinutesPickerControl(
        parent: LinearLayout,
        title: String,
        initialMinutes: Int,
        presets: List<Int>,
        allowCustom: Boolean,
        minVal: Int = 5,
        maxVal: Int = 60,
        onChanged: ((Int) -> Unit)? = null
    ): MinutesControlHandle {
        var currentMinutes = initialMinutes.coerceIn(minVal, maxVal)
        val (infoBg, infoBd, infoFg) = infoColors
        val infoFgColor = UiStyleHelper.parseColorCached(infoFg)

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = makeCardBg(themeCardAltHex, themeBorderHex, 12)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4)
                bottomMargin = dp(6)
            }
        }

        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        topRow.addView(
            TextView(context).apply {
                text = title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(secondaryTextColor)
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
        )
        val valueTv = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(accentColor)
            UiStyleHelper.applyTabularNums(this)
        }
        topRow.addView(valueTv)
        card.addView(topRow)

        val chipsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(2))
        }
        val presetButtons = mutableListOf<Pair<Int, Button>>()
        var customBtn: Button? = null

        fun refreshUi() {
            valueTv.text = DemoModeHelper.str(context, R.string.dur_m, currentMinutes)
            for ((p, btn) in presetButtons) {
                val active = (currentMinutes == p)
                btn.background = if (active) {
                    UiStyleHelper.rippleHairlineBg(context, infoBg, 99f, strokeHex = infoBd)
                } else {
                    UiStyleHelper.rippleHairlineBg(context, themeCardHex, 99f, strokeHex = themeBorderHex)
                }
                btn.setTextColor(if (active) infoFgColor else secondaryTextColor)
                btn.setTypeface(btn.typeface, if (active) Typeface.BOLD else Typeface.NORMAL)
            }
            customBtn?.let { cb ->
                val isCustomActive = currentMinutes !in presets
                cb.text = if (isCustomActive) {
                    "${DemoModeHelper.str(context, R.string.dur_m, currentMinutes)} ✎"
                } else {
                    DemoModeHelper.str(context, R.string.settings_custom_minutes_chip)
                }
                cb.background = if (isCustomActive) {
                    UiStyleHelper.rippleHairlineBg(context, infoBg, 99f, strokeHex = infoBd)
                } else {
                    UiStyleHelper.rippleHairlineBg(context, themeCardHex, 99f, strokeHex = themeBorderHex)
                }
                cb.setTextColor(if (isCustomActive) infoFgColor else secondaryTextColor)
                cb.setTypeface(cb.typeface, if (isCustomActive) Typeface.BOLD else Typeface.NORMAL)
            }
        }

        fun applyValue(newVal: Int) {
            val clamped = newVal.coerceIn(minVal, maxVal)
            if (clamped != currentMinutes) {
                currentMinutes = clamped
                refreshUi()
                onChanged?.invoke(currentMinutes)
            } else {
                refreshUi()
            }
        }

        for (p in presets) {
            val btn = Button(context).apply {
                text = DemoModeHelper.str(context, R.string.dur_m, p)
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(dp(10), dp(4), dp(10), dp(4))
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = dp(30)
                UiStyleHelper.applyTabularNums(this)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    applyValue(p)
                }
            }
            presetButtons.add(p to btn)
            chipsRow.addView(
                btn,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
            )
        }

        if (allowCustom) {
            val cb = Button(context).apply {
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(dp(10), dp(4), dp(10), dp(4))
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = dp(30)
                UiStyleHelper.applyTabularNums(this)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    val sheetRoot = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(20), dp(6), dp(20), dp(8))
                    }
                    sheetRoot.addView(TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.settings_custom_minutes_title)
                        setTextColor(primaryTextColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                        setTypeface(typeface, Typeface.BOLD)
                        setPadding(0, 0, 0, dp(4))
                    })
                    sheetRoot.addView(TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.settings_custom_minutes_hint)
                        setTextColor(mutedTextColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setPadding(0, 0, 0, dp(10))
                    })
                    val customEt = EditText(context).apply {
                        setText(currentMinutes.toString())
                        inputType = InputType.TYPE_CLASS_NUMBER
                        isSingleLine = true
                        styleEditText(this)
                        UiStyleHelper.applyTabularNums(this)
                        setSelection(text.length)
                    }
                    sheetRoot.addView(
                        customEt,
                        LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(12) }
                    )
                    val customDlg = UiStyleHelper.createBottomSheetDialog(context, sheetRoot, accentHex = themeAccent)
                    val btnRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                    val btnNo = Button(context).apply {
                        text = DemoModeHelper.str(context, R.string.ui_10cb154e)
                        isAllCaps = false
                        setTextColor(secondaryTextColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        background = UiStyleHelper.rippleHairlineBg(context, themeBtnHex, 12f)
                        setOnClickListener { customDlg.dismiss() }
                    }
                    val btnOk = Button(context).apply {
                        text = DemoModeHelper.str(context, R.string.settings_custom_apply)
                        isAllCaps = false
                        setTextColor(UiStyleHelper.onAccentColor())
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.primaryButtonBg(context, 12f)
                        setOnClickListener {
                            val parsed = customEt.text.toString().trim().toIntOrNull()
                            if (parsed != null) {
                                applyValue(parsed)
                            }
                            customDlg.dismiss()
                        }
                    }
                    btnRow.addView(btnNo, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) })
                    btnRow.addView(btnOk, LinearLayout.LayoutParams(0, dp(42), 1f))
                    sheetRoot.addView(btnRow)
                    customDlg.show()
                }
            }
            customBtn = cb
            chipsRow.addView(
                cb,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }

        val chipsScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            isHorizontalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(24))
            addView(chipsRow)
        }
        card.addView(
            chipsScroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        refreshUi()
        parent.addView(card)

        return MinutesControlHandle(
            getValue = { currentMinutes },
            setValue = { v -> applyValue(v) }
        )
    }

    fun showConfirmSheet(
        header: String,
        message: String,
        positiveLabel: String,
        negativeLabel: String,
        positiveDanger: Boolean,
        onPositive: () -> Unit,
        onNegative: () -> Unit
    ) {
        UiStyleHelper.showConfirmBottomSheet(
            context = context,
            header = header,
            message = message,
            positiveLabel = positiveLabel,
            negativeLabel = negativeLabel,
            style = if (positiveDanger) UiStyleHelper.ConfirmStyle.DANGER else UiStyleHelper.ConfirmStyle.ACCENT,
            cancelable = false,
            onPositive = onPositive,
            onNegative = onNegative
        )
    }

    fun showUnsavedChangesSheet(
        onDiscard: () -> Unit,
        onSaveNow: () -> Unit,
        onDismiss: () -> Unit
    ) {
        val sheetContent = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(6))
        }
        sheetContent.addView(TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_f5022ddc)
            setTextColor(warnIconColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.06f
        })
        sheetContent.addView(TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_4bb77aea)
            setTextColor(softTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(0, dp(8), 0, dp(16))
        })

        val sheet = UiStyleHelper.createBottomSheetDialog(context, sheetContent)
        sheet.setOnDismissListener { onDismiss() }

        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val bDiscard = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_34468d0c)
            isAllCaps = false
            setTextColor(negTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.dangerOutlineButtonBg(context, 12f)
            setOnClickListener {
                sheet.dismiss()
                onDiscard()
            }
        }
        val bSaveNow = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_0cf2248b)
            isAllCaps = false
            setTextColor(UiStyleHelper.onAccentColor())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.positiveButtonBg(context, 12f)
            UiStyleHelper.attachPressScale(this)
            setOnClickListener {
                sheet.dismiss()
                onSaveNow()
            }
        }
        row.addView(bDiscard, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
        row.addView(bSaveNow, LinearLayout.LayoutParams(0, dp(44), 1f))
        sheetContent.addView(row)

        val bKeepEditing = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_a82bc0d1)
            isAllCaps = false
            setTextColor(mutedTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            background = UiStyleHelper.rippleTransparentBg(context, 12f)
            setOnClickListener { sheet.dismiss() }
        }
        sheetContent.addView(
            bKeepEditing,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(4) }
        )
        sheet.show()
    }

    fun createOrgPickerButton(editOrg: EditText): LinearLayout {
        val labelTv = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val chevronIv = android.widget.ImageView(context).apply {
            setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_down, themeTextMuted, 18))
            scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
        }
        fun refreshPickerLabel() {
            val matched = UrlNormalizer.findKnownOrganization(editOrg.text?.toString())
            if (matched != null) {
                labelTv.text = "${matched.displayName} (${matched.slug})"
                labelTv.setTextColor(primaryTextColor)
            } else {
                labelTv.text = DemoModeHelper.str(context, R.string.org_picker_placeholder)
                labelTv.setTextColor(mutedTextColor)
            }
        }
        refreshPickerLabel()
        editOrg.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                refreshPickerLabel()
            }
        })

        val pickerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyleHelper.rippleHairlineBg(context, themeCardAltHex, 12f, strokeHex = themeBorderHex)
            setPadding(dp(14), dp(11), dp(12), dp(11))
            addView(labelTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
            addView(chevronIv, LinearLayout.LayoutParams(dp(18), dp(18)))
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                val sheetRoot = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(20), dp(6), dp(20), dp(10))
                }
                sheetRoot.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.org_picker_sheet_title)
                        setTextColor(accentColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        letterSpacing = 0.06f
                        setPadding(0, 0, 0, dp(10))
                    }
                )
                val sheetDialog = UiStyleHelper.createBottomSheetDialog(context, sheetRoot, accentHex = themeAccent)
                val currentMatched = UrlNormalizer.findKnownOrganization(editOrg.text?.toString())
                val (infoBg, infoBd, _) = infoColors

                for (org in UrlNormalizer.KNOWN_ORGANIZATIONS) {
                    val isSelected = currentMatched?.slug == org.slug
                    val optRow = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        background = if (isSelected) {
                            UiStyleHelper.rippleHairlineBg(context, infoBg, 12f, strokeHex = infoBd)
                        } else {
                            UiStyleHelper.rippleHairlineBg(context, themeCardAltHex, 12f, strokeHex = null)
                        }
                        setPadding(dp(14), dp(10), dp(14), dp(10))
                        setOnClickListener { v ->
                            UiStyleHelper.performTickHaptic(v)
                            sheetDialog.dismiss()
                            editOrg.setText(org.slug)
                            editOrg.setSelection(org.slug.length)
                        }
                    }
                    optRow.addView(
                        TextView(context).apply {
                            text = org.displayName
                            setTextColor(primaryTextColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                            setTypeface(typeface, Typeface.BOLD)
                        }
                    )
                    val subTxt = if (org.subtitle.isNotEmpty() && !org.subtitle.contains(".numeronwfm.")) {
                        "${org.subtitle} • ${org.slug}.numeronwfm.com"
                    } else {
                        "${org.slug}.numeronwfm.com"
                    }
                    optRow.addView(
                        TextView(context).apply {
                            text = subTxt
                            setTextColor(mutedTextColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                            setPadding(0, dp(2), 0, 0)
                        }
                    )
                    sheetRoot.addView(
                        optRow,
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(7)
                        }
                    )
                }

                val otherRow = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = UiStyleHelper.rippleHairlineBg(context, themeCardAltHex, 12f, strokeHex = themeBorderHex)
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    setOnClickListener { v ->
                        UiStyleHelper.performTickHaptic(v)
                        sheetDialog.dismiss()
                        if (UrlNormalizer.findKnownOrganization(editOrg.text?.toString()) != null) {
                            editOrg.setText("")
                        }
                        editOrg.requestFocus()
                        editOrg.setSelection(editOrg.text?.length ?: 0)
                    }
                }
                otherRow.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.org_picker_other_title)
                        setTextColor(primaryTextColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        setTypeface(typeface, Typeface.BOLD)
                    }
                )
                otherRow.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.org_picker_other_sub)
                        setTextColor(mutedTextColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setPadding(0, dp(2), 0, 0)
                    }
                )
                sheetRoot.addView(
                    otherRow,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(2)
                        bottomMargin = dp(6)
                    }
                )
                sheetRoot.addView(
                    UiStyleHelper.createSheetCloseButton(context, sheetDialog),
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40))
                )
                sheetDialog.show()
            }
        }
        return pickerRow
    }

    fun updateOrgUrlPreview(rawInput: String, tvOrgPreview: TextView) {
        val raw = rawInput.trim()
        if (raw.isEmpty()) {
            tvOrgPreview.visibility = View.GONE
        } else if (UrlNormalizer.isDemoInput(raw)) {
            tvOrgPreview.text = "→ ${DemoModeHelper.str(context, R.string.settings_org_preview_demo)}"
            tvOrgPreview.setTextColor(mutedTextColor)
            tvOrgPreview.visibility = View.VISIBLE
        } else {
            val norm = UrlNormalizer.normalizeOrgUrl(raw)
            if (norm.isNotEmpty()) {
                tvOrgPreview.text = "→ $norm"
                tvOrgPreview.setTextColor(accentColor)
                tvOrgPreview.visibility = View.VISIBLE
            } else {
                tvOrgPreview.visibility = View.GONE
            }
        }
    }

    fun checkForAppUpdate(
        isDialogDismissedProvider: () -> Boolean,
        updateBanner: View,
        updateBannerSubTv: TextView,
        versionSubTv: TextView
    ) {
        try {
            val appUpdateManager = AppUpdateManagerFactory.create(context.applicationContext)
            appUpdateManager.appUpdateInfo
                .addOnSuccessListener { info ->
                    val act = context as? Activity
                    if (isDialogDismissedProvider() || (act != null && (act.isFinishing || act.isDestroyed))) {
                        return@addOnSuccessListener
                    }
                    val availability = info.updateAvailability()
                    val updateAvailable =
                        availability == UpdateAvailability.UPDATE_AVAILABLE ||
                            availability == UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS
                    if (updateAvailable) {
                        val availCode = info.availableVersionCode()
                        updateBanner.visibility = View.VISIBLE
                        updateBannerSubTv.text = DemoModeHelper.str(context, R.string.update_banner_sub, availCode)
                        versionSubTv.visibility = View.GONE
                    } else {
                        versionSubTv.text = DemoModeHelper.str(context, R.string.ui_8ac84417)
                        versionSubTv.setTextColor(posTextColor)
                        versionSubTv.visibility = View.VISIBLE
                    }
                }
                .addOnFailureListener {
                    val act = context as? Activity
                    if (isDialogDismissedProvider() || (act != null && (act.isFinishing || act.isDestroyed))) {
                        return@addOnFailureListener
                    }
                    versionSubTv.text = DemoModeHelper.str(context, R.string.ui_7ec58c34)
                    versionSubTv.setTextColor(mutedTextColor)
                    versionSubTv.visibility = View.VISIBLE
                }
        } catch (_: Exception) {
            versionSubTv.text = DemoModeHelper.str(context, R.string.ui_7ec58c34)
            versionSubTv.setTextColor(mutedTextColor)
            versionSubTv.visibility = View.VISIBLE
        }
    }
}
