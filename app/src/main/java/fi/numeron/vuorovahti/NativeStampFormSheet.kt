package fi.numeron.vuorovahti

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.HORIZONTAL
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.VERTICAL
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import fi.numeron.vuorovahti.NativeStampView.Companion.FMT_FULL_DATE
import fi.numeron.vuorovahti.NativeStampView.Companion.FMT_TIME
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.drawable.RippleDrawable
import android.view.animation.DecelerateInterpolator
import androidx.core.graphics.ColorUtils

internal fun NativeStampView.showReasonCodeDialog() {
    val codes = currentState?.reasonCodes.orEmpty()
    if (codes.isEmpty()) return
    val altBg = UiStyleHelper.headerCellHex(context)
    val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
    val borderColor = UiStyleHelper.parseColorCached(UiStyleHelper.borderHex(context))
    val strongColor = UiStyleHelper.parseColorCached(UiStyleHelper.textStrongHex(context))
    val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
    val (infoBg, infoBd, _) = UiStyleHelper.infoColors(context)

    val root = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(dp(20), dp(4), dp(20), dp(6))
    }
    root.addView(
        TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_48e8be2d)
            setTextColor(accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.06f
            setPadding(0, 0, 0, dp(12))
        }
    )

    val dialog = UiStyleHelper.createBottomSheetDialog(context, root)

    for (code in codes) {
        val isSelected = (code.id == selectedReasonCodeId)
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = if (isSelected) {
                UiStyleHelper.rippleHairlineBg(context, infoBg, 12f, strokeHex = infoBd)
            } else {
                UiStyleHelper.rippleHairlineBg(context, altBg, 12f, strokeHex = UiStyleHelper.borderHex(context))
            }
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setOnClickListener {
                selectedReasonCodeId = code.id
                updateOptionsToggleText()
                dialog.dismiss()
            }
        }
        val rcIconHex = if (isSelected) UiStyleHelper.accentHex(context) else UiStyleHelper.textMutedHex(context)
        val rcIconView = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageDrawable(
                UiStyleHelper.tintedIconDrawable(
                    context,
                    UiStyleHelper.reasonCodeIconRes(code.label, code.id),
                    rcIconHex,
                    18
                )
            )
        }
        row.addView(rcIconView, LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(12) })
        row.addView(
            TextView(context).apply {
                text = code.label.trim()
                setTextColor(if (isSelected) strongColor else secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                setTypeface(typeface, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        )
        root.addView(
            row,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        )
    }

    val btnCancel = Button(context).apply {
        text = DemoModeHelper.str(context, R.string.ui_10cb154e)
        isAllCaps = false
        setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context)))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        background = UiStyleHelper.rippleTransparentBg(context, 12f)
        setOnClickListener { dialog.dismiss() }
    }
    root.addView(btnCancel, LayoutParams(LayoutParams.MATCH_PARENT, dp(40)))
    dialog.show()
}

internal fun NativeStampView.showStampFormSheet(stampId: Long?) {
    val isDemo = DemoModeHelper.isDemoEnabled(context)
    if (!isDemo) {
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) {
            Toast.makeText(
                context,
                DemoModeHelper.str(context, R.string.ui_f1bb9f37),
                Toast.LENGTH_LONG
            ).show()
            return
        }
    }

    val targetId = stampId ?: 0L
    val isEdit = targetId > 0L
    val isLight = UiStyleHelper.isLight(context)
    val sheetAccentHex = if (isEdit) UiStyleHelper.accentHex(context) else (if (isLight) "#16A34A" else "#22C55E")
    val altBg = UiStyleHelper.headerCellHex(context)
    val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
    val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
    val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
    val accentColor = UiStyleHelper.parseColorCached(sheetAccentHex)

    val root = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(dp(20), dp(4), dp(20), dp(8))
    }

    val greenAccentColor = UiStyleHelper.parseColorCached(if (isLight) "#16A34A" else "#22C55E")
    val redAccentColor = UiStyleHelper.parseColorCached(if (isLight) "#DC2626" else "#EF4444")
    val stampTitleTv = TextView(context).apply {
        text = (if (isEdit) {
            DemoModeHelper.str(context, R.string.ui_81b5c69c)
        } else {
            DemoModeHelper.str(context, R.string.ui_0d25ae91)
        }).uppercase()
        setTextColor(greenAccentColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        setTypeface(typeface, Typeface.BOLD)
        letterSpacing = 0.06f
        setPadding(0, 0, 0, dp(10))
    }
    root.addView(stampTitleTv)

    val loadingBox = LinearLayout(context).apply {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        setPadding(0, dp(28), 0, dp(28))
    }
    loadingBox.addView(
        ProgressBar(context).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(accentColor)
        },
        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
    )
    loadingBox.addView(
        TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_cc7dfaec)
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(10), 0, 0)
        }
    )
    root.addView(loadingBox)

    val formBox = LinearLayout(context).apply {
        orientation = VERTICAL
        visibility = View.GONE
    }
    root.addView(formBox)

    val dialog = UiStyleHelper.createBottomSheetDialog(context, root, accentHex = sheetAccentHex)
    var activeStampSheetJob: Job? = null
    var silentRefreshJob: Job? = null
    var reasonCodesJob: Job? = null
    var dirAccentAnimator: ValueAnimator? = null
    dialog.setOnDismissListener {
        dirAccentAnimator?.cancel()
        dirAccentAnimator = null
        activeStampSheetJob?.cancel()
        activeStampSheetJob = null
        silentRefreshJob?.cancel()
        silentRefreshJob = null
        reasonCodesJob?.cancel()
        reasonCodesJob = null
    }
    root.addView(
        createSheetCloseButton { dialog.dismiss() },
        LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(6) }
    )

    fun showPanelLoadError() {
        loadingBox.visibility = View.GONE
        formBox.removeAllViews()
        formBox.visibility = View.VISIBLE
        val (errBg, errBd, errFg) = UiStyleHelper.negativeColors(context)
        formBox.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.ui_a04c0dce)
                setTextColor(UiStyleHelper.parseColorCached(errFg))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.hairlineBg(context, errBg, 12f, errBd)
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }
        )
    }

    fun renderStampForm(panelState: StampEditPanelState, refreshForgottenInBg: Boolean = false) {
        if (!dialog.isShowing) return
        loadingBox.visibility = View.GONE
        formBox.removeAllViews()

        var selectedDir = panelState.direction
        var reasonList = panelState.reasonCodes.ifEmpty {
            currentState?.reasonCodes.orEmpty().ifEmpty {
                listOf(StampReasonCode(0, DemoModeHelper.str(context, R.string.ui_079a731b)))
            }
        }
        var selectedRcId = panelState.selectedReasonCodeId
        var selectedDate = ShiftDomainUtils.parseFlexibleServerDate(panelState.dateText) ?: LocalDate.now()
        var selectedTime = try {
            val parts = panelState.timeText.split(":")
            LocalTime.of(parts[0].toInt(), parts[1].toInt())
        } catch (_: Exception) {
            LocalTime.now().withSecond(0).withNano(0)
        }

        if (panelState.currentSummary.isNotEmpty()) {
            val curCard = LinearLayout(context).apply {
                orientation = VERTICAL
                background = UiStyleHelper.hairlineBg(context, altBg, 12f)
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            curCard.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.ui_539c5e6b)
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTypeface(typeface, Typeface.BOLD)
                    letterSpacing = 0.05f
                }
            )
            curCard.addView(
                TextView(context).apply {
                    text = panelState.currentSummary
                    setTextColor(primaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTypeface(typeface, Typeface.BOLD)
                    setPadding(0, dp(2), 0, 0)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            formBox.addView(
                curCard,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) }
            )
        }

        fun makeFieldLabel(label: String): TextView = TextView(context).apply {
            text = label
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(2), dp(6), 0, dp(4))
        }

        // Suunta (Sisään / Ulos)
        formBox.addView(makeFieldLabel(DemoModeHelper.str(context, R.string.ui_9c1aeba1)))
        val dirBar = UiStyleHelper.SlidingSegmentBar(context, paddingDp = 3).apply {
            applyTheme(altBg)
        }
        val btnDirIn = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.stamp_dir_in)
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = dp(36)
        }
        val btnDirOut = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.stamp_dir_out)
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = dp(36)
        }
        dirBar.addSegmentButton(btnDirIn, heightDp = 36)
        dirBar.addSegmentButton(btnDirOut, heightDp = 36)
        dirBar.selectIndex(if (selectedDir == "OUT") 1 else 0, animate = false)
        formBox.addView(
            dirBar,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) }
        )

        // Syykoodi
        formBox.addView(makeFieldLabel(DemoModeHelper.str(context, R.string.ui_21acb1f4)))
        val btnRc = Button(context).apply {
            isAllCaps = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = UiStyleHelper.rippleHairlineBg(context, altBg, 12f)
            setPadding(dp(12), dp(10), dp(10), dp(10))
            compoundDrawablePadding = dp(6)
            setCompoundDrawables(
                null,
                null,
                UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_down, UiStyleHelper.textMutedHex(context), 18),
                null
            )
        }
        fun refreshRcButton() {
            val cur = reasonList.firstOrNull { it.id == selectedRcId } ?: reasonList.firstOrNull()
            if (cur != null) {
                selectedRcId = cur.id
                btnRc.text = cur.label.trim()
                btnRc.compoundDrawablePadding = dp(8)
                btnRc.setCompoundDrawables(
                    UiStyleHelper.tintedIconDrawable(
                        context,
                        UiStyleHelper.reasonCodeIconRes(cur.label, cur.id),
                        UiStyleHelper.textSecondaryHex(context),
                        16
                    ),
                    null,
                    UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_down, UiStyleHelper.textMutedHex(context), 18),
                    null
                )
            }
        }
        refreshRcButton()
        formBox.addView(
            btnRc,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) }
        )

        fun reloadReasonCodesForCurrentSelection() {
            val reqDir = selectedDir
            reasonCodesJob?.cancel()
            reasonCodesJob = scope.launch {
                val updatedCodes = NumeronApiClient.fetchForgottenStampReasonCodes(
                    context = context,
                    date = selectedDate,
                    time = selectedTime,
                    direction = reqDir,
                    stampId = panelState.stampId
                )
                if (dialog.isShowing && selectedDir == reqDir && !updatedCodes.isNullOrEmpty()) {
                    reasonList = updatedCodes
                    refreshRcButton()
                }
            }
        }

        var updateDirAccent: ((Boolean) -> Unit)? = null

        btnDirIn.setOnClickListener {
            if (selectedDir != "IN") {
                UiStyleHelper.performTickHaptic(it)
                selectedDir = "IN"
                dirBar.selectIndex(0, animate = true)
                updateDirAccent?.invoke(true)
                reloadReasonCodesForCurrentSelection()
            }
        }
        btnDirOut.setOnClickListener {
            if (selectedDir != "OUT") {
                UiStyleHelper.performTickHaptic(it)
                selectedDir = "OUT"
                dirBar.selectIndex(1, animate = true)
                updateDirAccent?.invoke(true)
                reloadReasonCodesForCurrentSelection()
            }
        }

        btnRc.setOnClickListener {
            if (reasonList.isEmpty()) return@setOnClickListener
            val rcRoot = LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(dp(20), dp(4), dp(20), dp(6))
            }
            rcRoot.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.ui_48e8be2d)
                    setTextColor(accentColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    letterSpacing = 0.06f
                    setPadding(0, 0, 0, dp(10))
                }
            )
            val rcDialog = UiStyleHelper.createBottomSheetDialog(context, rcRoot, accentHex = sheetAccentHex)
            val (infoBg, infoBd, _) = UiStyleHelper.infoColors(context)
            for (code in reasonList) {
                val active = code.id == selectedRcId
                val rowBtn = Button(context).apply {
                    text = code.label.trim()
                    isAllCaps = false
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    setTextColor(if (active) primaryColor else secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTypeface(typeface, if (active) Typeface.BOLD else Typeface.NORMAL)
                    compoundDrawablePadding = dp(10)
                    setCompoundDrawables(
                        UiStyleHelper.tintedIconDrawable(
                            context,
                            UiStyleHelper.reasonCodeIconRes(code.label, code.id),
                            if (active) UiStyleHelper.accentHex(context) else UiStyleHelper.textMutedHex(context),
                            17
                        ),
                        null,
                        null,
                        null
                    )
                    background = if (active) {
                        UiStyleHelper.rippleHairlineBg(context, infoBg, 12f, strokeHex = infoBd)
                    } else {
                        UiStyleHelper.rippleHairlineBg(context, altBg, 12f, strokeHex = UiStyleHelper.borderHex(context))
                    }
                    setPadding(dp(14), dp(11), dp(14), dp(11))
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        selectedRcId = code.id
                        refreshRcButton()
                        rcDialog.dismiss()
                    }
                }
                rcRoot.addView(
                    rowBtn,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) }
                )
            }
            rcDialog.show()
        }

        // Päivämäärä ja Kellonaika rinnakkain
        val dateTimeRow = LinearLayout(context).apply { orientation = HORIZONTAL }
        val dateCol = LinearLayout(context).apply { orientation = VERTICAL }
        dateCol.addView(makeFieldLabel(DemoModeHelper.str(context, R.string.ui_2a6247ba)))
        val btnDate = Button(context).apply {
            text = selectedDate.format(FMT_FULL_DATE)
            isAllCaps = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setTextColor(if (panelState.isDateLocked) mutedColor else primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = UiStyleHelper.rippleHairlineBg(context, altBg, 12f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            UiStyleHelper.applyTabularNums(this)
            isEnabled = !panelState.isDateLocked
            alpha = if (panelState.isDateLocked) 0.65f else 1f
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                DatePickerDialog(
                    context, UiStyleHelper.pickerDialogTheme(context),
                    { _, y, m, d ->
                        selectedDate = LocalDate.of(y, m + 1, d)
                        text = selectedDate.format(FMT_FULL_DATE)
                        reloadReasonCodesForCurrentSelection()
                    },
                    selectedDate.year,
                    selectedDate.monthValue - 1,
                    selectedDate.dayOfMonth
                ).show()
            }
        }
        dateCol.addView(btnDate, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val timeCol = LinearLayout(context).apply { orientation = VERTICAL }
        timeCol.addView(makeFieldLabel(DemoModeHelper.str(context, R.string.ui_8cd52795)))
        val btnTime = Button(context).apply {
            text = selectedTime.format(FMT_TIME)
            isAllCaps = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = UiStyleHelper.rippleHairlineBg(context, altBg, 12f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            UiStyleHelper.applyTabularNums(this)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                TimePickerDialog(
                    context, UiStyleHelper.pickerDialogTheme(context),
                    { _, h, min ->
                        selectedTime = LocalTime.of(h, min)
                        text = selectedTime.format(FMT_TIME)
                    },
                    selectedTime.hour,
                    selectedTime.minute,
                    true
                ).show()
            }
        }
        timeCol.addView(btnTime, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        dateTimeRow.addView(dateCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.15f).apply { marginEnd = dp(8) })
        dateTimeRow.addView(timeCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 0.85f))
        formBox.addView(
            dateTimeRow,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) }
        )

        val (infBg, infBd, infFg) = UiStyleHelper.infoColors(context)
        val txtTimeWindowHint = TextView(context).apply {
            text = panelState.timeWindowHint
            setTextColor(UiStyleHelper.parseColorCached(infFg))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            background = UiStyleHelper.hairlineBg(context, infBg, 10f, infBd)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            visibility = if (panelState.timeWindowHint.isNotEmpty()) View.VISIBLE else View.GONE
        }
        formBox.addView(
            txtTimeWindowHint,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2)
                bottomMargin = dp(6)
            }
        )

        // Lisätiedot / selite
        val commentLabelText = if (isEdit) {
            DemoModeHelper.str(context, R.string.ui_c0692987)
        } else {
            DemoModeHelper.str(context, R.string.ui_07970f68)
        }
        formBox.addView(makeFieldLabel(commentLabelText))

        val txtCounter = TextView(context).apply {
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(2), dp(4), 0, dp(8))
            UiStyleHelper.applyTabularNums(this)
        }
        val editSheetComment = EditText(context).apply {
            setText(panelState.commentText)
            hint = DemoModeHelper.str(context, R.string.ui_949c0083)
            setTextColor(primaryColor)
            setHintTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textHintHex(context)))
            textSize = 14f
            minLines = 2
            maxLines = 4
            gravity = Gravity.TOP or Gravity.START
            background = UiStyleHelper.hairlineBg(context, altBg, 12f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        UiStyleHelper.attachCharCounter(editSheetComment, txtCounter, 255)
        formBox.addView(editSheetComment, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        formBox.addView(txtCounter, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val txtSheetError = TextView(context).apply {
            val (errBg, errBd, errFg) = UiStyleHelper.negativeColors(context)
            setTextColor(UiStyleHelper.parseColorCached(errFg))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.hairlineBg(context, errBg, 10f, errBd)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            visibility = View.GONE
        }
        formBox.addView(
            txtSheetError,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) }
        )

        val btnSaveSheet = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_0cf2248b)
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)
            UiStyleHelper.attachPressScale(this)
        }
        var lastDirOut: Boolean? = null
        val applyDirAccent: (Boolean) -> Unit = { animate ->
            val isOut = selectedDir.equals("OUT", ignoreCase = true)
            val prevOut = lastDirOut
            lastDirOut = isOut

            val targetTitleCol = if (isOut) redAccentColor else greenAccentColor
            val targetStartCol = UiStyleHelper.parseColorCached(if (isOut) "#DC2626" else "#16A34A")
            val targetEndCol = UiStyleHelper.parseColorCached(if (isOut) "#B91C1C" else "#15803D")
            val finalSaveBg = if (isOut) {
                UiStyleHelper.rippleGradientRoundedBg(context, "#DC2626", "#B91C1C", 12f)
            } else {
                UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)
            }

            dirAccentAnimator?.cancel()
            dirAccentAnimator = null

            if (animate && prevOut != null && prevOut != isOut) {
                val fromTitleCol = stampTitleTv.currentTextColor
                val fromStartCol = UiStyleHelper.parseColorCached(if (prevOut) "#DC2626" else "#16A34A")
                val fromEndCol = UiStyleHelper.parseColorCached(if (prevOut) "#B91C1C" else "#15803D")
                val radiusPx = UiStyleHelper.dpF(context, 12f)
                val animGrad = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(fromStartCol, fromEndCol)
                ).apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = radiusPx
                }
                val mask = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = radiusPx
                    setColor(Color.WHITE)
                }
                btnSaveSheet.background = RippleDrawable(
                    ColorStateList.valueOf(UiStyleHelper.parseColorCached("#44FFFFFF")),
                    animGrad,
                    mask
                )
                var cancelled = false
                dirAccentAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 200L
                    interpolator = DecelerateInterpolator()
                    addUpdateListener { va ->
                        val f = va.animatedFraction
                        val blendedTitle = ColorUtils.blendARGB(fromTitleCol, targetTitleCol, f)
                        val blendedStart = ColorUtils.blendARGB(fromStartCol, targetStartCol, f)
                        val blendedEnd = ColorUtils.blendARGB(fromEndCol, targetEndCol, f)
                        stampTitleTv.setTextColor(blendedTitle)
                        UiStyleHelper.updateBottomSheetAccentColor(dialog, blendedTitle)
                        dirBar.setIndicatorColors(blendedStart, blendedEnd)
                        animGrad.colors = intArrayOf(blendedStart, blendedEnd)
                    }
                    addListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationCancel(animation: Animator) {
                            cancelled = true
                        }
                        override fun onAnimationEnd(animation: Animator) {
                            dirAccentAnimator = null
                            if (!cancelled) {
                                stampTitleTv.setTextColor(targetTitleCol)
                                UiStyleHelper.updateBottomSheetAccentColor(dialog, targetTitleCol)
                                dirBar.setIndicatorColors(targetStartCol, targetEndCol)
                                btnSaveSheet.background = finalSaveBg
                            }
                        }
                    })
                    start()
                }
            } else {
                stampTitleTv.setTextColor(targetTitleCol)
                UiStyleHelper.updateBottomSheetAccentColor(dialog, targetTitleCol)
                dirBar.setIndicatorColors(targetStartCol, targetEndCol)
                btnSaveSheet.background = finalSaveBg
            }
        }
        updateDirAccent = applyDirAccent
        applyDirAccent(false)
        val btnDeleteSheet = Button(context).apply {
            val (negBg, negBd, negFg) = UiStyleHelper.negativeColors(context)
            text = DemoModeHelper.str(context, R.string.ui_f8c6aad9)
            isAllCaps = false
            setTextColor(UiStyleHelper.parseColorCached(negFg))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, negBg, 12f, "#33F87171", negBd)
            visibility = if (panelState.canDelete) View.VISIBLE else View.GONE
        }

        fun setSheetBusy(busy: Boolean) {
            btnSaveSheet.isEnabled = !busy
            btnDeleteSheet.isEnabled = !busy
            btnSaveSheet.alpha = if (busy) 0.6f else 1f
            btnDeleteSheet.alpha = if (busy) 0.6f else 1f
        }

        btnSaveSheet.setOnClickListener {
            val note = editSheetComment.text?.toString()?.trim().orEmpty()
            if (isEdit && note.isEmpty()) {
                UiStyleHelper.performStampErrorHaptic(context)
                txtSheetError.text = DemoModeHelper.str(context, R.string.ui_81196800)
                txtSheetError.visibility = View.VISIBLE
                return@setOnClickListener
            }
            if (isDemo) {
                txtSheetError.visibility = View.GONE
                DemoModeHelper.saveDemoEditedOrMissingStamp(
                    context = context,
                    stampId = panelState.stampId,
                    direction = selectedDir,
                    date = selectedDate,
                    time = selectedTime
                )
                UiStyleHelper.performStampSuccessHaptic(context)
                dialog.dismiss()
                loadState(forceNetwork = false, fromSwipe = false)
                ShiftWidgetProvider.updateAllWidgets(context)
                QuickStampTileService.requestTileUpdate(context)
                Toast.makeText(
                    context,
                    DemoModeHelper.str(context, R.string.ui_2d93a757),
                    Toast.LENGTH_SHORT
                ).show()
                return@setOnClickListener
            }
            txtSheetError.visibility = View.GONE
            setSheetBusy(true)
            activeStampSheetJob?.cancel()
            activeStampSheetJob = scope.launch saveStampJob@{
                val res = NumeronApiClient.saveEditedOrMissingStamp(
                    context = context,
                    stampId = panelState.stampId,
                    direction = selectedDir,
                    reasonCodeId = selectedRcId,
                    date = selectedDate,
                    time = selectedTime,
                    comment = note
                )
                if (!dialog.isShowing) return@saveStampJob
                setSheetBusy(false)
                when (res) {
                    is StampSubmitResult.Success -> {
                        UiStyleHelper.performStampSuccessHaptic(context)
                        dialog.dismiss()
                        res.updatedState?.let {
                            currentState = it
                            selectedReasonCodeId = it.defaultReasonCode
                            lastNetworkFetchMs = System.currentTimeMillis()
                            renderStateIfChanged(it, forceRender = true)
                        } ?: loadState(forceNetwork = true, fromSwipe = false)
                        ShiftWidgetProvider.updateAllWidgets(context)
                        QuickStampTileService.requestTileUpdate(context)
                        Toast.makeText(
                            context,
                            DemoModeHelper.str(context, R.string.ui_2d93a757),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    is StampSubmitResult.ValidationRejected -> {
                        UiStyleHelper.performStampErrorHaptic(context)
                        txtSheetError.text = res.message
                        txtSheetError.visibility = View.VISIBLE
                    }
                    is StampSubmitResult.Failed -> {
                        UiStyleHelper.performStampErrorHaptic(context)
                        txtSheetError.text = res.message
                        txtSheetError.visibility = View.VISIBLE
                    }
                    else -> {}
                }
            }
        }

        btnDeleteSheet.setOnClickListener {
            val note = editSheetComment.text?.toString()?.trim().orEmpty()
            if (note.isEmpty()) {
                UiStyleHelper.performStampErrorHaptic(context)
                txtSheetError.text = DemoModeHelper.str(context, R.string.ui_0cffc1ba)
                txtSheetError.visibility = View.VISIBLE
                return@setOnClickListener
            }
            UiStyleHelper.performTickHaptic(it)
            UiStyleHelper.showConfirmBottomSheet(
                context = context,
                header = DemoModeHelper.str(context, R.string.ui_12218c3f),
                message = DemoModeHelper.str(context, R.string.ui_df0d8d68),
                positiveLabel = DemoModeHelper.str(context, R.string.ui_f8c6aad9),
                style = UiStyleHelper.ConfirmStyle.DANGER,
                onPositive = {
                    if (isDemo) {
                        DemoModeHelper.deleteDemoStamp(context, panelState.stampId)
                        UiStyleHelper.performStampSuccessHaptic(context)
                        dialog.dismiss()
                        loadState(forceNetwork = false, fromSwipe = false)
                        ShiftWidgetProvider.updateAllWidgets(context)
                        QuickStampTileService.requestTileUpdate(context)
                        Toast.makeText(
                            context,
                            DemoModeHelper.str(context, R.string.ui_4d6f1f6b),
                            Toast.LENGTH_SHORT
                        ).show()
                        return@showConfirmBottomSheet
                    }
                    txtSheetError.visibility = View.GONE
                    setSheetBusy(true)
                    activeStampSheetJob?.cancel()
                    activeStampSheetJob = scope.launch deleteStampJob@{
                        val delRes = NumeronApiClient.deleteStamp(context, panelState.stampId, note)
                        if (!dialog.isShowing) return@deleteStampJob
                        setSheetBusy(false)
                        when (delRes) {
                            is StampSubmitResult.Success -> {
                                UiStyleHelper.performStampSuccessHaptic(context)
                                dialog.dismiss()
                                delRes.updatedState?.let {
                                    currentState = it
                                    lastNetworkFetchMs = System.currentTimeMillis()
                                    renderStateIfChanged(it, forceRender = true)
                                } ?: loadState(forceNetwork = true, fromSwipe = false)
                                ShiftWidgetProvider.updateAllWidgets(context)
                                QuickStampTileService.requestTileUpdate(context)
                                Toast.makeText(
                                    context,
                                    DemoModeHelper.str(context, R.string.ui_4d6f1f6b),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                            is StampSubmitResult.ValidationRejected -> {
                                UiStyleHelper.performStampErrorHaptic(context)
                                txtSheetError.text = delRes.message
                                txtSheetError.visibility = View.VISIBLE
                            }
                            is StampSubmitResult.Failed -> {
                                UiStyleHelper.performStampErrorHaptic(context)
                                txtSheetError.text = delRes.message
                                txtSheetError.visibility = View.VISIBLE
                            }
                            else -> {}
                        }
                    }
                }
            )
        }

        formBox.addView(btnSaveSheet, LayoutParams(LayoutParams.MATCH_PARENT, dp(46)))
        if (panelState.canDelete) {
            formBox.addView(
                btnDeleteSheet,
                LayoutParams(LayoutParams.MATCH_PARENT, dp(42)).apply { topMargin = dp(8) }
            )
        }
        formBox.visibility = View.VISIBLE

        if (!isEdit && refreshForgottenInBg) {
            silentRefreshJob?.cancel()
            silentRefreshJob = scope.launch {
                val freshPanel = try {
                    NumeronApiClient.fetchStampEditPanelState(context, 0L)
                } catch (_: Exception) {
                    null
                }
                if (!dialog.isShowing || freshPanel == null) return@launch
                if (freshPanel.timeWindowHint.isNotEmpty()) {
                    txtTimeWindowHint.text = freshPanel.timeWindowHint
                    txtTimeWindowHint.visibility = View.VISIBLE
                }
                if (freshPanel.reasonCodes.isNotEmpty() && selectedDir == freshPanel.direction) {
                    reasonList = freshPanel.reasonCodes
                    if (reasonList.none { it.id == selectedRcId }) {
                        selectedRcId = freshPanel.selectedReasonCodeId
                    }
                    refreshRcButton()
                }
            }
        }
    }

    dialog.show()

    if (isDemo) {
        renderStampForm(
            panelState = DemoModeHelper.buildDemoStampEditPanelState(context, targetId),
            refreshForgottenInBg = false
        )
        return
    }

    val memCachedPanel = NumeronApiClient.getMemoryCachedStampPanel(context, targetId)
    if (memCachedPanel != null) {
        renderStampForm(
            panelState = memCachedPanel,
            refreshForgottenInBg = !isEdit && NumeronApiClient.needsForgottenTemplateRefresh(context)
        )
    } else if (!isEdit) {
        val cur = currentState
        val instantFallback = cur?.takeIf { it.reasonCodes.isNotEmpty() }?.let { st ->
            val fallbackDir = if (st.nextDirection.equals("OUT", ignoreCase = true)) "OUT" else "IN"
            StampEditPanelState(
                stampId = 0L,
                currentSummary = "",
                direction = fallbackDir,
                reasonCodes = st.reasonCodes,
                selectedReasonCodeId = st.defaultReasonCode,
                dateText = LocalDate.now().format(FMT_FULL_DATE),
                isDateLocked = false,
                timeText = LocalTime.now().withSecond(0).withNano(0).format(FMT_TIME),
                commentText = "",
                timeWindowHint = "",
                canDelete = false,
                verificationToken = st.verificationToken
            )
        }
        if (instantFallback != null) {
            renderStampForm(panelState = instantFallback, refreshForgottenInBg = true)
        } else {
            activeStampSheetJob = scope.launch {
                val diskPanel = withContext(Dispatchers.IO) {
                    NumeronApiClient.getCachedStampPanel(context, 0L)
                }
                if (!dialog.isShowing) return@launch
                if (diskPanel != null) {
                    renderStampForm(
                        panelState = diskPanel,
                        refreshForgottenInBg = NumeronApiClient.needsForgottenTemplateRefresh(context)
                    )
                    return@launch
                }
                val loaded = NumeronApiClient.fetchStampEditPanelState(context, 0L)
                if (!dialog.isShowing) return@launch
                if (loaded != null) {
                    renderStampForm(loaded, refreshForgottenInBg = false)
                } else {
                    showPanelLoadError()
                }
            }
        }
    } else {
        activeStampSheetJob = scope.launch {
            val loaded = NumeronApiClient.fetchStampEditPanelState(context, targetId)
            if (!dialog.isShowing) return@launch
            if (loaded != null) {
                renderStampForm(loaded, refreshForgottenInBg = false)
            } else {
                showPanelLoadError()
            }
        }
    }
}

internal fun NativeStampView.createSheetCloseButton(onClick: () -> Unit): Button =
    Button(context).apply {
        text = DemoModeHelper.str(context, R.string.ui_a4b30410)
        isAllCaps = false
        setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context)))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        background = UiStyleHelper.rippleTransparentBg(context, 12f)
        setOnClickListener { onClick() }
    }
