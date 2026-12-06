package fi.numeron.vuorovahti

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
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
import android.widget.SeekBar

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

    val bgColor: Int = Color.parseColor(themeBgHex)
    val cardColor: Int = Color.parseColor(themeCardHex)
    val borderColor: Int = Color.parseColor(themeBorderHex)
    val primaryTextColor: Int = Color.parseColor(themeTextPrimary)
    val softTextColor: Int = Color.parseColor(themeTextSoft)
    val secondaryTextColor: Int = Color.parseColor(themeTextSecondary)
    val mutedTextColor: Int = Color.parseColor(themeTextMuted)
    val hintTextColor: Int = Color.parseColor(themeTextHint)
    val accentColor: Int = Color.parseColor(themeAccent)
    val posTextColor: Int = Color.parseColor(themePosText)
    val negTextColor: Int = Color.parseColor(themeNegText)
    val warnIconColor: Int = Color.parseColor(themeWarnIcon)

    private val collapsibleAnimators = HashMap<View, ValueAnimator>()

    fun dp(v: Int): Int = UiStyleHelper.dp(context, v)

    fun cancelAllAnimations() {
        collapsibleAnimators.values.toList().forEach { it.cancel() }
        collapsibleAnimators.clear()
    }

    fun makeCardBg(
        fillHex: String = themeCardHex,
        strokeHex: String = themeBorderHex,
        radiusDp: Int = 14
    ): GradientDrawable = GradientDrawable().apply {
        setColor(Color.parseColor(fillHex))
        setStroke(1, Color.parseColor(strokeHex))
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
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                    }
                    override fun onAnimationEnd(animation: Animator) {
                        collapsibleAnimators.remove(container)
                        if (!cancelled) {
                            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                            container.layoutParams = lp
                            container.alpha = 1f
                        }
                    }
                })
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
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                    }
                    override fun onAnimationEnd(animation: Animator) {
                        collapsibleAnimators.remove(container)
                        if (!cancelled) {
                            container.visibility = View.GONE
                            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                            container.layoutParams = lp
                            container.alpha = 1f
                        }
                    }
                })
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
            setTypeface(null, Typeface.BOLD)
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
        btn.setTextColor(Color.parseColor(textHex))
        btn.isAllCaps = false
        btn.textSize = 14f
        btn.setTypeface(null, Typeface.BOLD)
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
            setTypeface(null, Typeface.BOLD)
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
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(
                    accentColor,
                    Color.parseColor(if (isLight) "#FFFFFF" else "#94A3B8")
                )
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(
                    Color.parseColor(if (isLight) "#BAE6FD" else "#1E3A5F"),
                    Color.parseColor(if (isLight) "#CBD5E1" else "#233040")
                )
            )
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
            setTypeface(null, Typeface.BOLD)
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
        val dotActiveStrokeColor = if (isLight) Color.parseColor("#0F172A") else Color.WHITE
        val dotIdleStrokeColor = Color.parseColor(if (isLight) "#330F172A" else "#33FFFFFF")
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
        val stroke = Color.parseColor(if (isLight) "#260F172A" else "#33FFFFFF")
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
            solidLbl.setTypeface(null, if (!selectedTinted) Typeface.BOLD else Typeface.NORMAL)
            tintedLbl.setTextColor(if (selectedTinted) primaryTextColor else mutedTextColor)
            tintedLbl.setTypeface(null, if (selectedTinted) Typeface.BOLD else Typeface.NORMAL)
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
                setTypeface(null, Typeface.BOLD)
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

    fun createMinutesSliderControl(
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
        var suppressSeek = false
        val (infoBg, infoBd, infoFg) = infoColors
        val infoFgColor = Color.parseColor(infoFg)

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
            setTypeface(null, Typeface.BOLD)
            setTextColor(accentColor)
            UiStyleHelper.applyTabularNums(this)
        }
        topRow.addView(valueTv)
        card.addView(topRow)

        val seekBar = SeekBar(context).apply {
            max = 11 // 5..60 min, 5 min portain
            progressTintList = ColorStateList.valueOf(accentColor)
            thumbTintList = ColorStateList.valueOf(accentColor)
            progressBackgroundTintList = ColorStateList.valueOf(borderColor)
            setPadding(dp(4), dp(8), dp(4), dp(6))
        }
        card.addView(
            seekBar,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val chipsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(2))
        }
        val presetButtons = mutableListOf<Pair<Int, Button>>()
        var customBtn: Button? = null

        fun refreshUi(syncSeekBar: Boolean) {
            valueTv.text = "$currentMinutes min"
            if (syncSeekBar) {
                suppressSeek = true
                seekBar.progress = ((currentMinutes.coerceIn(5, 60) - 5) / 5).coerceIn(0, 11)
                suppressSeek = false
            }
            for ((p, btn) in presetButtons) {
                val active = (currentMinutes == p)
                btn.background = if (active) {
                    UiStyleHelper.rippleHairlineBg(context, infoBg, 99f, strokeHex = infoBd)
                } else {
                    UiStyleHelper.rippleHairlineBg(context, themeCardHex, 99f, strokeHex = themeBorderHex)
                }
                btn.setTextColor(if (active) infoFgColor else secondaryTextColor)
                btn.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            }
            customBtn?.let { cb ->
                val isCustomActive = currentMinutes !in presets
                cb.text = if (isCustomActive) {
                    "$currentMinutes min ✎"
                } else {
                    DemoModeHelper.str(context, R.string.settings_custom_minutes_chip)
                }
                cb.background = if (isCustomActive) {
                    UiStyleHelper.rippleHairlineBg(context, infoBg, 99f, strokeHex = infoBd)
                } else {
                    UiStyleHelper.rippleHairlineBg(context, themeCardHex, 99f, strokeHex = themeBorderHex)
                }
                cb.setTextColor(if (isCustomActive) infoFgColor else secondaryTextColor)
                cb.setTypeface(null, if (isCustomActive) Typeface.BOLD else Typeface.NORMAL)
            }
        }

        fun applyValue(newVal: Int, syncSeekBar: Boolean) {
            val clamped = newVal.coerceIn(minVal, maxVal)
            if (clamped != currentMinutes || syncSeekBar) {
                currentMinutes = clamped
                refreshUi(syncSeekBar = syncSeekBar)
                onChanged?.invoke(currentMinutes)
            }
        }

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || suppressSeek) return
                val snapped = (progress + 1) * 5
                if (snapped != currentMinutes) {
                    sb?.let { UiStyleHelper.performTickHaptic(it) }
                    applyValue(snapped, syncSeekBar = false)
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        for (p in presets) {
            val btn = Button(context).apply {
                text = "$p min"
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
                    applyValue(p, syncSeekBar = true)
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
                        setTypeface(null, Typeface.BOLD)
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
                        setTextColor(Color.WHITE)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        setTypeface(null, Typeface.BOLD)
                        background = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)
                        setOnClickListener {
                            val parsed = customEt.text.toString().trim().toIntOrNull()
                            if (parsed != null) {
                                applyValue(parsed, syncSeekBar = true)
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
            addView(chipsRow)
        }
        card.addView(
            chipsScroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        refreshUi(syncSeekBar = true)
        parent.addView(card)

        return MinutesControlHandle(
            getValue = { currentMinutes },
            setValue = { v -> applyValue(v, syncSeekBar = true) }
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
        val sheetContent = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(8))
        }
        sheetContent.addView(TextView(context).apply {
            text = header.uppercase()
            setTextColor(if (positiveDanger) warnIconColor else accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.06f
        })
        sheetContent.addView(TextView(context).apply {
            text = message
            setTextColor(softTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(0, dp(8), 0, dp(16))
        })
        val sheet = UiStyleHelper.createBottomSheetDialog(context, sheetContent)
        sheet.setCancelable(false)
        sheet.setCanceledOnTouchOutside(false)
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val bNeg = Button(context).apply {
            text = negativeLabel
            isAllCaps = false
            setTextColor(secondaryTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            background = UiStyleHelper.rippleHairlineBg(context, themeBtnHex, 12f)
            setOnClickListener {
                sheet.dismiss()
                onNegative()
            }
        }
        val bPos = Button(context).apply {
            text = positiveLabel
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(null, Typeface.BOLD)
            background = if (positiveDanger) {
                UiStyleHelper.rippleGradientRoundedBg(context, "#DC2626", "#B91C1C", 12f)
            } else {
                UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)
            }
            UiStyleHelper.attachPressScale(this)
            setOnClickListener {
                sheet.dismiss()
                onPositive()
            }
        }
        row.addView(bNeg, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
        row.addView(bPos, LinearLayout.LayoutParams(0, dp(44), 1f))
        sheetContent.addView(row)
        sheet.show()
    }

    fun showUnsavedChangesSheet(
        en: Boolean,
        onDiscard: () -> Unit,
        onSaveNow: () -> Unit,
        onDismiss: () -> Unit
    ) {
        val (themeNegBg, themeNegBd, _) = negativeColors
        val sheetContent = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(6))
        }
        sheetContent.addView(TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_f5022ddc)
            setTextColor(warnIconColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.BOLD)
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
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, themeNegBg, 12f, "#33F87171", themeNegBd)
            setOnClickListener {
                sheet.dismiss()
                onDiscard()
            }
        }
        val bSaveNow = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_0cf2248b)
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)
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

    fun checkForAppUpdate(
        en: Boolean,
        isDialogDismissedProvider: () -> Boolean,
        updateBanner: View,
        updateBannerSubTv: TextView,
        versionSubTv: TextView,
        btnUpdateApp: View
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
                        updateBannerSubTv.text = if (en) {
                            "A newer version (build $availCode) is available on Google Play. Please update for the latest fixes."
                        } else {
                            "Uudempi versio (koontiversio $availCode) on saatavilla Google Playssa. Päivitä sovellus saadaksesi uusimmat korjaukset."
                        }
                        versionSubTv.text = if (en) "Outdated – update available (build $availCode)" else "Vanhentunut – uusi versio saatavilla (koontiversio $availCode)"
                        versionSubTv.setTextColor(warnIconColor)
                        versionSubTv.visibility = View.VISIBLE
                        btnUpdateApp.visibility = View.VISIBLE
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
