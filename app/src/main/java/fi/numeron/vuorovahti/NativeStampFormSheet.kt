package fi.numeron.vuorovahti

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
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

internal fun NativeStampView.showReasonCodeDialog() {
    val codes = currentState?.reasonCodes.orEmpty()
    if (codes.isEmpty()) return
    val en = DemoModeHelper.isEnglish(context)
    val altBg = UiStyleHelper.cardAltHex(context)
    val accentColor = Color.parseColor(UiStyleHelper.accentHex(context))
    val borderColor = Color.parseColor(UiStyleHelper.borderHex(context))
    val strongColor = Color.parseColor(UiStyleHelper.textStrongHex(context))
    val secondaryColor = Color.parseColor(UiStyleHelper.textSecondaryHex(context))
    val (infoBg, infoBd, _) = UiStyleHelper.infoColors(context)

    val root = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(dp(20), dp(4), dp(20), dp(6))
    }
    root.addView(
        TextView(context).apply {
            text = if (en) "SELECT REASON CODE" else "VALITSE SYYKOODI"
            setTextColor(accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.BOLD)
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
                UiStyleHelper.rippleHairlineBg(context, altBg, 12f, strokeHex = null)
            }
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setOnClickListener {
                selectedReasonCodeId = code.id
                updateOptionsToggleText()
                dialog.dismiss()
            }
        }
        val dot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (isSelected) accentColor else borderColor)
            }
        }
        row.addView(dot, LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(12) })
        row.addView(
            TextView(context).apply {
                text = code.label
                setTextColor(if (isSelected) strongColor else secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                setTypeface(null, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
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
        text = if (en) "Cancel" else "Peruuta"
        isAllCaps = false
        setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        background = UiStyleHelper.rippleTransparentBg(context, 12f)
        setOnClickListener { dialog.dismiss() }
    }
    root.addView(btnCancel, LayoutParams(LayoutParams.MATCH_PARENT, dp(40)))
    dialog.show()
}

internal fun NativeStampView.showStampFormSheet(stampId: Long?) {
    val en = DemoModeHelper.isEnglish(context)
    if (DemoModeHelper.isDemoEnabled(context)) {
        Toast.makeText(
            context,
            if (en) "Demo mode: Stamp editing is disabled" else "Demotila: Leimauksen muokkaus ei ole käytössä demossa",
            Toast.LENGTH_SHORT
        ).show()
        return
    }
    val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
    if (baseUrl.isBlank()) {
        Toast.makeText(
            context,
            if (en) "Set organization ID in settings first" else "Aseta ensin organisaatiotunnus asetuksista",
            Toast.LENGTH_LONG
        ).show()
        return
    }

    val targetId = stampId ?: 0L
    val isEdit = targetId > 0L
    val isLight = UiStyleHelper.isLight(context)
    val sheetAccentHex = if (isEdit) UiStyleHelper.accentHex(context) else (if (isLight) "#16A34A" else "#22C55E")
    val altBg = UiStyleHelper.cardAltHex(context)
    val btnBg = UiStyleHelper.headerCellHex(context)
    val primaryColor = Color.parseColor(UiStyleHelper.textPrimaryHex(context))
    val secondaryColor = Color.parseColor(UiStyleHelper.textSecondaryHex(context))
    val mutedColor = Color.parseColor(UiStyleHelper.textMutedHex(context))
    val accentColor = Color.parseColor(sheetAccentHex)

    val root = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(dp(20), dp(4), dp(20), dp(8))
    }

    root.addView(
        TextView(context).apply {
            text = if (en) "TIME STAMPING" else "TYÖAIKALEIMAUS"
            setTextColor(accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.06f
        }
    )
    root.addView(
        TextView(context).apply {
            text = if (isEdit) {
                if (en) "Edit stamp" else "Muokkaa leimausta"
            } else {
                if (en) "New stamp" else "Uusi leimaus"
            }
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(2), 0, dp(10))
        }
    )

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
            text = if (en) "Loading stamp details…" else "Haetaan leimauksen tietoja…"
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
    dialog.setOnDismissListener {
        activeStampSheetJob?.cancel()
        activeStampSheetJob = null
    }
    root.addView(
        createSheetCloseButton(en) { dialog.dismiss() },
        LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(6) }
    )
    dialog.show()

    activeStampSheetJob = scope.launch {
        val panelState = NumeronApiClient.fetchStampEditPanelState(context, targetId)
        if (!dialog.isShowing) return@launch
        loadingBox.visibility = View.GONE

        if (panelState == null) {
            formBox.visibility = View.VISIBLE
            val (errBg, errBd, errFg) = UiStyleHelper.negativeColors(context)
            formBox.addView(
                TextView(context).apply {
                    text = if (en) "Could not load stamp form. Check connection and try again."
                    else "Leimauslomakkeen lataus epäonnistui. Tarkista yhteys ja yritä uudelleen."
                    setTextColor(Color.parseColor(errFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setTypeface(null, Typeface.BOLD)
                    background = UiStyleHelper.hairlineBg(context, errBg, 12f, errBd)
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                }
            )
            return@launch
        }

        var selectedDir = panelState.direction
        var reasonList = panelState.reasonCodes.ifEmpty {
            currentState?.reasonCodes.orEmpty().ifEmpty {
                listOf(StampReasonCode(0, if (en) "Normal working time" else "Normaali työaika"))
            }
        }
        var selectedRcId = panelState.selectedReasonCodeId
        var selectedDate = try {
            LocalDate.parse(panelState.dateText, FMT_FULL_DATE)
        } catch (_: Exception) {
            LocalDate.now()
        }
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
                    text = if (en) "CURRENT STAMP" else "NYKYINEN LEIMAUS"
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTypeface(null, Typeface.BOLD)
                    letterSpacing = 0.05f
                }
            )
            curCard.addView(
                TextView(context).apply {
                    text = panelState.currentSummary
                    setTextColor(primaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTypeface(null, Typeface.BOLD)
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
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(2), dp(6), 0, dp(4))
        }

        // Suunta (Sisään / Ulos)
        formBox.addView(makeFieldLabel(if (en) "Direction" else "Suunta"))
        val dirBar = UiStyleHelper.SlidingSegmentBar(context, paddingDp = 3).apply {
            applyTheme(altBg)
        }
        val btnDirIn = Button(context).apply {
            text = if (en) "In" else "Sisään"
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = dp(36)
        }
        val btnDirOut = Button(context).apply {
            text = if (en) "Out" else "Ulos"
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
        formBox.addView(makeFieldLabel(if (en) "Reason code" else "Syykoodi"))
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
                btnRc.text = cur.label
            }
        }
        refreshRcButton()
        formBox.addView(
            btnRc,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) }
        )

        fun reloadReasonCodesForCurrentSelection() {
            scope.launch {
                val updatedCodes = NumeronApiClient.fetchForgottenStampReasonCodes(
                    context = context,
                    date = selectedDate,
                    time = selectedTime,
                    direction = selectedDir,
                    stampId = panelState.stampId
                )
                if (dialog.isShowing && !updatedCodes.isNullOrEmpty()) {
                    reasonList = updatedCodes
                    refreshRcButton()
                }
            }
        }

        btnDirIn.setOnClickListener {
            if (selectedDir != "IN") {
                UiStyleHelper.performTickHaptic(it)
                selectedDir = "IN"
                dirBar.selectIndex(0, animate = true)
                reloadReasonCodesForCurrentSelection()
            }
        }
        btnDirOut.setOnClickListener {
            if (selectedDir != "OUT") {
                UiStyleHelper.performTickHaptic(it)
                selectedDir = "OUT"
                dirBar.selectIndex(1, animate = true)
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
                    text = if (en) "SELECT REASON CODE" else "VALITSE SYYKOODI"
                    setTextColor(accentColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTypeface(null, Typeface.BOLD)
                    letterSpacing = 0.06f
                    setPadding(0, 0, 0, dp(10))
                }
            )
            val rcDialog = UiStyleHelper.createBottomSheetDialog(context, rcRoot, accentHex = sheetAccentHex)
            val (infoBg, infoBd, _) = UiStyleHelper.infoColors(context)
            for (code in reasonList) {
                val active = code.id == selectedRcId
                val rowBtn = Button(context).apply {
                    text = code.label
                    isAllCaps = false
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    setTextColor(if (active) primaryColor else secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
                    background = if (active) {
                        UiStyleHelper.rippleHairlineBg(context, infoBg, 12f, strokeHex = infoBd)
                    } else {
                        UiStyleHelper.rippleHairlineBg(context, altBg, 12f, strokeHex = null)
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
        dateCol.addView(makeFieldLabel(if (en) "Date" else "Päivämäärä"))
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
        timeCol.addView(makeFieldLabel(if (en) "Time" else "Kellonaika"))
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

        if (panelState.timeWindowHint.isNotEmpty()) {
            val (infBg, infBd, infFg) = UiStyleHelper.infoColors(context)
            formBox.addView(
                TextView(context).apply {
                    text = panelState.timeWindowHint
                    setTextColor(Color.parseColor(infFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    background = UiStyleHelper.hairlineBg(context, infBg, 10f, infBd)
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                },
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(2)
                    bottomMargin = dp(6)
                }
            )
        }

        // Lisätiedot / selite
        val commentLabelText = if (isEdit) {
            if (en) "Comment (required for edit/delete)" else "Lisätiedot (pakollinen muokattaessa/poistettaessa)"
        } else {
            if (en) "Comment" else "Lisätiedot"
        }
        formBox.addView(makeFieldLabel(commentLabelText))

        val txtCounter = TextView(context).apply {
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(2), dp(4), 0, dp(8))
            UiStyleHelper.applyTabularNums(this)
        }
        fun updateCounter(len: Int) {
            val rem = (255 - len).coerceAtLeast(0)
            txtCounter.text = if (en) "Characters left: $rem" else "Merkkejä jäljellä: $rem"
        }

        val editSheetComment = EditText(context).apply {
            setText(panelState.commentText)
            hint = if (en) "Write a note" else "Kirjoita selite"
            setTextColor(primaryColor)
            setHintTextColor(Color.parseColor(UiStyleHelper.textHintHex(context)))
            textSize = 14f
            minLines = 2
            maxLines = 4
            gravity = Gravity.TOP or Gravity.START
            background = UiStyleHelper.hairlineBg(context, altBg, 12f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            filters = arrayOf(InputFilter.LengthFilter(255))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    updateCounter(s?.length ?: 0)
                }
            })
        }
        updateCounter(panelState.commentText.length)
        formBox.addView(editSheetComment, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        formBox.addView(txtCounter, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val txtSheetError = TextView(context).apply {
            val (errBg, errBd, errFg) = UiStyleHelper.negativeColors(context)
            setTextColor(Color.parseColor(errFg))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.hairlineBg(context, errBg, 10f, errBd)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            visibility = View.GONE
        }
        formBox.addView(
            txtSheetError,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) }
        )

        val btnSaveSheet = Button(context).apply {
            text = if (en) "Save" else "Tallenna"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)
            UiStyleHelper.attachPressScale(this)
        }
        val btnDeleteSheet = Button(context).apply {
            val (negBg, negBd, negFg) = UiStyleHelper.negativeColors(context)
            text = if (en) "Delete" else "Poista"
            isAllCaps = false
            setTextColor(Color.parseColor(negFg))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(null, Typeface.BOLD)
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
                txtSheetError.text = if (en) "Please enter a comment when editing a stamp." else "Kirjoita selite leimausta muokattaessa."
                txtSheetError.visibility = View.VISIBLE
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
                            if (en) "Stamp saved" else "Leimaus tallennettu",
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
                txtSheetError.text = if (en) "Please enter a comment before deleting." else "Kirjoita selite ennen leimauksen poistoa."
                txtSheetError.visibility = View.VISIBLE
                return@setOnClickListener
            }
            UiStyleHelper.performTickHaptic(it)
            val confirmRoot = LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(dp(20), dp(4), dp(20), dp(8))
            }
            confirmRoot.addView(
                TextView(context).apply {
                    text = if (en) "DELETE STAMP" else "POISTA LEIMAUS"
                    setTextColor(Color.parseColor(UiStyleHelper.negativeTextHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTypeface(null, Typeface.BOLD)
                    letterSpacing = 0.06f
                }
            )
            confirmRoot.addView(
                TextView(context).apply {
                    text = if (en) "Are you sure you want to delete this stamp?" else "Haluatko varmasti poistaa tämän leimauksen?"
                    setTextColor(secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setPadding(0, dp(8), 0, dp(16))
                }
            )
            val confirmSheet = UiStyleHelper.createBottomSheetDialog(context, confirmRoot)
            val cRow = LinearLayout(context).apply { orientation = HORIZONTAL }
            val bNo = Button(context).apply {
                text = if (en) "Cancel" else "Peruuta"
                isAllCaps = false
                setTextColor(secondaryColor)
                background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
                setOnClickListener { confirmSheet.dismiss() }
            }
            val bYes = Button(context).apply {
                text = if (en) "Delete" else "Poista"
                isAllCaps = false
                setTextColor(Color.WHITE)
                setTypeface(null, Typeface.BOLD)
                background = UiStyleHelper.rippleGradientRoundedBg(context, "#DC2626", "#B91C1C", 12f)
                setOnClickListener {
                    confirmSheet.dismiss()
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
                                    if (en) "Stamp deleted" else "Leimaus poistettu",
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
            }
            cRow.addView(bNo, LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
            cRow.addView(bYes, LayoutParams(0, dp(44), 1f))
            confirmRoot.addView(cRow)
            confirmSheet.show()
        }

        formBox.addView(btnSaveSheet, LayoutParams(LayoutParams.MATCH_PARENT, dp(46)))
        if (panelState.canDelete) {
            formBox.addView(
                btnDeleteSheet,
                LayoutParams(LayoutParams.MATCH_PARENT, dp(42)).apply { topMargin = dp(8) }
            )
        }
        formBox.visibility = View.VISIBLE
    }
}

internal fun NativeStampView.createSheetCloseButton(en: Boolean, onClick: () -> Unit): Button =
    Button(context).apply {
        text = if (en) "Close" else "Sulje"
        isAllCaps = false
        setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        background = UiStyleHelper.rippleTransparentBg(context, 12f)
        setOnClickListener { onClick() }
    }
