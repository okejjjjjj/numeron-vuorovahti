package fi.numeron.vuorovahti

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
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
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Toiveiden luonti- ja muokkauslomake (erotettu NativeRequestsView.kt-tiedostosta).
 */
internal fun NativeRequestsView.openRequestFormSheetInternal(
    requestId: Int? = null,
    preselectedDate: LocalDate? = null,
    preselectedTypeId: Int? = null
) {
    val en = DemoModeHelper.isEnglish(context)
    if (DemoModeHelper.isDemoEnabled(context)) {
        Toast.makeText(
            context,
            if (en) "Demo mode: Request editing is disabled" else "Demotila: Toiveen muokkaus ei ole käytössä demossa",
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

    val isEdit = requestId != null && requestId > 0
    val accentHex = UiStyleHelper.accentHex(context)
    val altBg = UiStyleHelper.cardAltHex(context)
    val btnBg = UiStyleHelper.headerCellHex(context)
    val primaryColor = Color.parseColor(UiStyleHelper.textPrimaryHex(context))
    val secondaryColor = Color.parseColor(UiStyleHelper.textSecondaryHex(context))
    val mutedColor = Color.parseColor(UiStyleHelper.textMutedHex(context))
    val accentColor = Color.parseColor(accentHex)

    val root = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(dp(20), dp(4), dp(20), dp(8))
    }

    root.addView(
        TextView(context).apply {
            text = if (en) "REQUESTS" else "TOIVEET"
            setTextColor(accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.06f
        }
    )
    val titleTv = TextView(context).apply {
        text = if (isEdit) {
            if (en) "Edit request" else "Muokkaa toivetta"
        } else {
            if (en) "New request" else "Uusi toive"
        }
        setTextColor(primaryColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
        setTypeface(null, Typeface.BOLD)
        setPadding(0, dp(2), 0, dp(10))
    }
    root.addView(titleTv)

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
            text = if (en) "Loading request form…" else "Haetaan toivelomaketta…"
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

    val dialog = UiStyleHelper.createBottomSheetDialog(context, root, accentHex = accentHex)
    var activeFormJob: Job? = null
    dialog.setOnDismissListener {
        activeFormJob?.cancel()
        activeFormJob = null
    }
    val btnClose = Button(context).apply {
        text = if (en) "Close" else "Sulje"
        isAllCaps = false
        setTextColor(mutedColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        background = UiStyleHelper.rippleTransparentBg(context, 12f)
        setOnClickListener { dialog.dismiss() }
    }
    root.addView(btnClose, LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(6) })
    dialog.show()

    fun populateForm(
        initialState: RequestFormState,
        minAllowedDate: LocalDate? = null,
        fallbackDate: LocalDate? = preselectedDate
    ) {
        if (!dialog.isShowing) return
        loadingBox.visibility = View.GONE
        formBox.removeAllViews()
        formBox.visibility = View.VISIBLE

        var activeState = initialState
        var selectedTypeId = activeState.selectedTypeId
        var isFullDay = activeState.isFullDay
        val defaultAllowedDate = fallbackDate?.takeIf { minAllowedDate == null || !it.isBefore(minAllowedDate) }
            ?: minAllowedDate
            ?: LocalDate.now()
        var dateFrom = try {
            LocalDate.parse(activeState.dateFromText, NativeRequestsView.FMT_DATE)
        } catch (_: Exception) {
            defaultAllowedDate
        }
        if (!isEdit && minAllowedDate != null && dateFrom.isBefore(minAllowedDate)) {
            dateFrom = defaultAllowedDate
        }
        var dateTo = try {
            LocalDate.parse(activeState.dateToText, NativeRequestsView.FMT_DATE)
        } catch (_: Exception) {
            dateFrom
        }
        if (dateTo.isBefore(dateFrom)) {
            dateTo = dateFrom
        }
        var timeFrom = try {
            val p = activeState.timeFromText.split(":")
            LocalTime.of(p[0].toInt(), p[1].toInt())
        } catch (_: Exception) {
            LocalTime.of(8, 0)
        }
        var timeTo = try {
            val p = activeState.timeToText.split(":")
            LocalTime.of(p[0].toInt(), p[1].toInt())
        } catch (_: Exception) {
            LocalTime.of(16, 0)
        }

        fun makeLabel(label: String): TextView = TextView(context).apply {
            text = label
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(2), dp(6), 0, dp(4))
        }

        if (activeState.statusText.isNotEmpty()) {
            val (sBg, sBd, sFg) = when (activeState.statusCode) {
                50 -> UiStyleHelper.positiveColors(context)
                40 -> UiStyleHelper.warningColors(context)
                80 -> UiStyleHelper.negativeColors(context)
                else -> UiStyleHelper.infoColors(context)
            }
            formBox.addView(
                TextView(context).apply {
                    text = activeState.statusText
                    setTextColor(Color.parseColor(sFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTypeface(null, Typeface.BOLD)
                    background = UiStyleHelper.hairlineBg(context, sBg, 10f, sBd)
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                },
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) }
            )
        }

        if (activeState.setupMessage.isNotEmpty()) {
            val (iBg, iBd, iFg) = UiStyleHelper.infoColors(context)
            formBox.addView(
                TextView(context).apply {
                    text = activeState.setupMessage
                    setTextColor(Color.parseColor(iFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    background = UiStyleHelper.hairlineBg(context, iBg, 10f, iBd)
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                },
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) }
            )
        }

        // Toivetyyppi
        formBox.addView(makeLabel(if (en) "Request type" else "Toivetyyppi"))
        val btnType = Button(context).apply {
            isAllCaps = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setTextColor(if (activeState.isTypeReadOnly) mutedColor else primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = UiStyleHelper.rippleHairlineBg(context, altBg, 12f)
            setPadding(dp(12), dp(10), dp(10), dp(10))
            compoundDrawablePadding = dp(6)
            isEnabled = !activeState.isTypeReadOnly
            alpha = if (activeState.isTypeReadOnly) 0.7f else 1f
            if (!activeState.isTypeReadOnly) {
                setCompoundDrawables(
                    null,
                    null,
                    UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_down, UiStyleHelper.textMutedHex(context), 18),
                    null
                )
            }
        }
        val currentOpt = activeState.requestTypes.firstOrNull { it.id == selectedTypeId }
            ?: activeState.requestTypes.firstOrNull()
        if (currentOpt != null) {
            selectedTypeId = currentOpt.id
            btnType.text = currentOpt.label
        } else {
            btnType.text = if (en) "Select request type" else "Valitse toivetyyppi"
        }
        formBox.addView(
            btnType,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) }
        )

        btnType.setOnClickListener {
            if (activeState.requestTypes.isEmpty() || activeState.isTypeReadOnly) return@setOnClickListener
            val typeRoot = LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(dp(20), dp(4), dp(20), dp(6))
            }
            typeRoot.addView(
                TextView(context).apply {
                    text = if (en) "SELECT REQUEST TYPE" else "VALITSE TOIVETYYPPI"
                    setTextColor(accentColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTypeface(null, Typeface.BOLD)
                    letterSpacing = 0.06f
                    setPadding(0, 0, 0, dp(10))
                }
            )
            val typeDialog = UiStyleHelper.createBottomSheetDialog(context, typeRoot, accentHex = accentHex)
            val (infoBg, infoBd, _) = UiStyleHelper.infoColors(context)
            for (opt in activeState.requestTypes) {
                val active = opt.id == selectedTypeId
                val rowBtn = Button(context).apply {
                    text = opt.label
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
                        typeDialog.dismiss()
                        if (opt.id != selectedTypeId) {
                            formBox.visibility = View.GONE
                            loadingBox.visibility = View.VISIBLE
                            activeFormJob?.cancel()
                            activeFormJob = scope.launch {
                                val reloaded = NumeronApiClient.fetchRequestFormState(
                                    context = context,
                                    requestId = null,
                                    preselectedDate = dateFrom,
                                    preselectedTypeId = opt.id
                                )
                                if (reloaded != null) {
                                    populateForm(reloaded, minAllowedDate, dateFrom)
                                } else {
                                    selectedTypeId = opt.id
                                    btnType.text = opt.label
                                    loadingBox.visibility = View.GONE
                                    formBox.visibility = View.VISIBLE
                                }
                            }
                        }
                    }
                }
                typeRoot.addView(
                    rowBtn,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) }
                )
            }
            typeDialog.show()
        }

        // Koko päivän -kytkin
        val timeFromBox = LinearLayout(context).apply { orientation = VERTICAL }
        val timeToBox = LinearLayout(context).apply { orientation = VERTICAL }
        val dateToBox = LinearLayout(context).apply { orientation = VERTICAL }

        fun syncTimeAndDateVisibility() {
            val showTimes = !isFullDay
            timeFromBox.visibility = if (showTimes) View.VISIBLE else View.GONE
            timeToBox.visibility = if (showTimes) View.VISIBLE else View.GONE
            if (activeState.isOneDayOnly) {
                dateTo = dateFrom
            }
            dateToBox.visibility = if (activeState.isOneDayOnly) View.GONE else View.VISIBLE
        }

        if (activeState.showFullDaySwitch) {
            val fdRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = UiStyleHelper.hairlineBg(context, altBg, 12f)
                setPadding(dp(12), dp(9), dp(12), dp(9))
            }
            fdRow.addView(
                TextView(context).apply {
                    text = if (en) "All day" else "Koko päivän"
                    setTextColor(primaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTypeface(null, Typeface.BOLD)
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            )
            val swFullDay = Switch(context).apply {
                isChecked = isFullDay
                isEnabled = activeState.canSave
                setOnCheckedChangeListener { swView, checked ->
                    UiStyleHelper.performTickHaptic(swView)
                    isFullDay = checked
                    syncTimeAndDateVisibility()
                }
            }
            fdRow.addView(swFullDay)
            formBox.addView(
                fdRow,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(4)
                    bottomMargin = dp(6)
                }
            )
        }

        // Alkaa (päivä + kellonaika)
        val fmtDmy = NativeRequestsView.FMT_DATE
        val fmtHm = NativeRequestsView.FMT_TIME

        val startRow = LinearLayout(context).apply { orientation = HORIZONTAL }
        val dateFromBox = LinearLayout(context).apply { orientation = VERTICAL }
        dateFromBox.addView(makeLabel(if (en) "Start date" else "Alkaa"))
        val btnDateFrom = Button(context).apply {
            text = dateFrom.format(fmtDmy)
            isAllCaps = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setTextColor(if (activeState.canSave) primaryColor else mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = UiStyleHelper.rippleHairlineBg(context, altBg, 12f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            UiStyleHelper.applyTabularNums(this)
            isEnabled = activeState.canSave
        }
        dateFromBox.addView(btnDateFrom, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        timeFromBox.addView(makeLabel(if (en) "Start time" else "Alkaa klo"))
        val btnTimeFrom = Button(context).apply {
            text = timeFrom.format(fmtHm)
            isAllCaps = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setTextColor(if (activeState.canSave && !activeState.isTimeFromReadOnly) primaryColor else mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = UiStyleHelper.rippleHairlineBg(context, altBg, 12f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            UiStyleHelper.applyTabularNums(this)
            isEnabled = activeState.canSave && !activeState.isTimeFromReadOnly
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                TimePickerDialog(
                    context, UiStyleHelper.pickerDialogTheme(context),
                    { _, h, min ->
                        timeFrom = LocalTime.of(h, min)
                        text = timeFrom.format(fmtHm)
                    },
                    timeFrom.hour,
                    timeFrom.minute,
                    true
                ).show()
            }
        }
        timeFromBox.addView(btnTimeFrom, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        startRow.addView(dateFromBox, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.15f).apply { marginEnd = dp(8) })
        startRow.addView(timeFromBox, LayoutParams(0, LayoutParams.WRAP_CONTENT, 0.85f))
        formBox.addView(
            startRow,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4) }
        )

        // Päättyy (päivä + kellonaika)
        val endRow = LinearLayout(context).apply { orientation = HORIZONTAL }
        dateToBox.addView(makeLabel(if (en) "End date" else "Päättyy"))
        val btnDateTo = Button(context).apply {
            text = dateTo.format(fmtDmy)
            isAllCaps = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setTextColor(if (activeState.canSave && !activeState.isDateToReadOnly) primaryColor else mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = UiStyleHelper.rippleHairlineBg(context, altBg, 12f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            UiStyleHelper.applyTabularNums(this)
            isEnabled = activeState.canSave && !activeState.isDateToReadOnly
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                val minEndDate = if (!isEdit && minAllowedDate != null && dateFrom.isBefore(minAllowedDate)) {
                    minAllowedDate
                } else {
                    dateFrom
                }
                val initialEnd = if (dateTo.isBefore(minEndDate)) minEndDate else dateTo
                val picker = DatePickerDialog(
                    context, UiStyleHelper.pickerDialogTheme(context),
                    { _, y, m, d ->
                        val picked = LocalDate.of(y, m + 1, d)
                        dateTo = if (picked.isBefore(minEndDate)) minEndDate else picked
                        text = dateTo.format(fmtDmy)
                    },
                    initialEnd.year,
                    initialEnd.monthValue - 1,
                    initialEnd.dayOfMonth
                )
                picker.datePicker.minDate = minEndDate
                    .atStartOfDay(ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli()
                picker.show()
            }
        }
        dateToBox.addView(btnDateTo, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        btnDateFrom.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            val initialStart = if (!isEdit && minAllowedDate != null && dateFrom.isBefore(minAllowedDate)) {
                minAllowedDate
            } else {
                dateFrom
            }
            val picker = DatePickerDialog(
                context, UiStyleHelper.pickerDialogTheme(context),
                { _, y, m, d ->
                    val picked = LocalDate.of(y, m + 1, d)
                    dateFrom = if (!isEdit && minAllowedDate != null && picked.isBefore(minAllowedDate)) {
                        minAllowedDate
                    } else {
                        picked
                    }
                    btnDateFrom.text = dateFrom.format(fmtDmy)
                    if (activeState.isOneDayOnly || dateTo.isBefore(dateFrom)) {
                        dateTo = dateFrom
                        btnDateTo.text = dateTo.format(fmtDmy)
                    }
                },
                initialStart.year,
                initialStart.monthValue - 1,
                initialStart.dayOfMonth
            )
            if (!isEdit && minAllowedDate != null) {
                picker.datePicker.minDate = minAllowedDate
                    .atStartOfDay(ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli()
            }
            picker.show()
        }

        timeToBox.addView(makeLabel(if (en) "End time" else "Päättyy klo"))
        val btnTimeTo = Button(context).apply {
            text = timeTo.format(fmtHm)
            isAllCaps = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setTextColor(if (activeState.canSave && !activeState.isTimeToReadOnly) primaryColor else mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = UiStyleHelper.rippleHairlineBg(context, altBg, 12f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            UiStyleHelper.applyTabularNums(this)
            isEnabled = activeState.canSave && !activeState.isTimeToReadOnly
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                TimePickerDialog(
                    context, UiStyleHelper.pickerDialogTheme(context),
                    { _, h, min ->
                        timeTo = LocalTime.of(h, min)
                        text = timeTo.format(fmtHm)
                    },
                    timeTo.hour,
                    timeTo.minute,
                    true
                ).show()
            }
        }
        timeToBox.addView(btnTimeTo, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        endRow.addView(dateToBox, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.15f).apply { marginEnd = dp(8) })
        endRow.addView(timeToBox, LayoutParams(0, LayoutParams.WRAP_CONTENT, 0.85f))
        formBox.addView(
            endRow,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) }
        )
        syncTimeAndDateVisibility()

        // Info-kenttä
        formBox.addView(makeLabel(if (en) "Info / Note" else "Lisätiedot"))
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
        val editInfo = EditText(context).apply {
            setText(activeState.infoText)
            hint = if (en) "Optional note" else "Valinnainen lisätieto"
            setTextColor(if (activeState.canSave) primaryColor else mutedColor)
            setHintTextColor(Color.parseColor(UiStyleHelper.textHintHex(context)))
            textSize = 14f
            minLines = 2
            maxLines = 4
            gravity = Gravity.TOP or Gravity.START
            background = UiStyleHelper.hairlineBg(context, altBg, 12f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            isEnabled = activeState.canSave
            filters = arrayOf(InputFilter.LengthFilter(255))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    updateCounter(s?.length ?: 0)
                }
            })
        }
        updateCounter(activeState.infoText.length)
        formBox.addView(editInfo, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        formBox.addView(txtCounter, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val txtErr = TextView(context).apply {
            val (errBg, errBd, errFg) = UiStyleHelper.negativeColors(context)
            setTextColor(Color.parseColor(errFg))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.hairlineBg(context, errBg, 10f, errBd)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            visibility = View.GONE
        }
        formBox.addView(
            txtErr,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) }
        )

        val btnSave = Button(context).apply {
            text = if (en) "Save" else "Tallenna"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)
            UiStyleHelper.attachPressScale(this)
            visibility = if (activeState.canSave) View.VISIBLE else View.GONE
        }
        val btnDelete = Button(context).apply {
            val (negBg, negBd, negFg) = UiStyleHelper.negativeColors(context)
            text = if (en) "Delete request" else "Poista toive"
            isAllCaps = false
            setTextColor(Color.parseColor(negFg))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, negBg, 12f, "#33F87171", negBd)
            visibility = if (activeState.canDelete) View.VISIBLE else View.GONE
        }

        fun setBusy(busy: Boolean) {
            btnSave.isEnabled = !busy
            btnDelete.isEnabled = !busy
            btnSave.alpha = if (busy) 0.6f else 1f
            btnDelete.alpha = if (busy) 0.6f else 1f
        }

        btnSave.setOnClickListener {
            val effectiveEnd = if (activeState.isOneDayOnly) dateFrom else dateTo
            if (effectiveEnd.isBefore(dateFrom)) {
                val orderErr = if (en) "End date cannot be before start date" else "Loppupäivä ei voi olla ennen alkupäivää"
                UiStyleHelper.performStampErrorHaptic(context)
                txtErr.text = orderErr
                txtErr.visibility = View.VISIBLE
                return@setOnClickListener
            }
            if (!isEdit) {
                var blockMsg = getNewRequestBlockReason(dateFrom, en)
                if (blockMsg == null && effectiveEnd.isAfter(dateFrom)) {
                    var cursor = dateFrom.plusDays(1)
                    var guardDays = 0
                    while (!cursor.isAfter(effectiveEnd) && guardDays < 366) {
                        blockMsg = getNewRequestBlockReason(cursor, en)
                        if (blockMsg != null) break
                        cursor = cursor.plusDays(1)
                        guardDays++
                    }
                    if (blockMsg == null) {
                        blockMsg = getNewRequestBlockReason(effectiveEnd, en)
                    }
                }
                if (blockMsg != null) {
                    Toast.makeText(context, blockMsg, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
            }
            txtErr.visibility = View.GONE
            setBusy(true)
            activeFormJob?.cancel()
            activeFormJob = scope.launch {
                val res = NumeronApiClient.submitRequestForm(
                    context = context,
                    formState = activeState,
                    selectedTypeId = selectedTypeId,
                    isFullDay = isFullDay,
                    dateFromText = dateFrom.format(fmtDmy),
                    timeFromText = timeFrom.format(fmtHm),
                    dateToText = dateTo.format(fmtDmy),
                    timeToText = timeTo.format(fmtHm),
                    infoText = editInfo.text?.toString()?.trim().orEmpty(),
                    isDelete = false
                )
                if (!dialog.isShowing) return@launch
                setBusy(false)
                when (res) {
                    is RequestSubmitResult.Success -> {
                        UiStyleHelper.performStampSuccessHaptic(context)
                        dialog.dismiss()
                        refreshAfterWebEdit()
                        onRequestSaved?.invoke()
                        Toast.makeText(
                            context,
                            if (en) "Request saved" else "Toive tallennettu",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    is RequestSubmitResult.Rejected -> {
                        UiStyleHelper.performStampErrorHaptic(context)
                        txtErr.text = res.message
                        txtErr.visibility = View.VISIBLE
                    }
                    is RequestSubmitResult.Failed -> {
                        UiStyleHelper.performStampErrorHaptic(context)
                        txtErr.text = res.message
                        txtErr.visibility = View.VISIBLE
                    }
                }
            }
        }

        btnDelete.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            val confirmRoot = LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(dp(20), dp(4), dp(20), dp(8))
            }
            confirmRoot.addView(
                TextView(context).apply {
                    text = if (en) "DELETE REQUEST" else "POISTA TOIVE"
                    setTextColor(Color.parseColor(UiStyleHelper.negativeTextHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTypeface(null, Typeface.BOLD)
                    letterSpacing = 0.06f
                }
            )
            confirmRoot.addView(
                TextView(context).apply {
                    text = if (en) "Are you sure you want to delete this request?" else "Haluatko varmasti poistaa tämän toiveen?"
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
                    txtErr.visibility = View.GONE
                    setBusy(true)
                    activeFormJob?.cancel()
                    activeFormJob = scope.launch {
                        val delRes = NumeronApiClient.submitRequestForm(
                            context = context,
                            formState = activeState,
                            selectedTypeId = selectedTypeId,
                            isFullDay = isFullDay,
                            dateFromText = dateFrom.format(fmtDmy),
                            timeFromText = timeFrom.format(fmtHm),
                            dateToText = dateTo.format(fmtDmy),
                            timeToText = timeTo.format(fmtHm),
                            infoText = editInfo.text?.toString()?.trim().orEmpty(),
                            isDelete = true
                        )
                        if (!dialog.isShowing) return@launch
                        setBusy(false)
                        when (delRes) {
                            is RequestSubmitResult.Success -> {
                                UiStyleHelper.performStampSuccessHaptic(context)
                                dialog.dismiss()
                                refreshAfterWebEdit()
                                onRequestSaved?.invoke()
                                Toast.makeText(
                                    context,
                                    if (en) "Request deleted" else "Toive poistettu",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                            is RequestSubmitResult.Rejected -> {
                                UiStyleHelper.performStampErrorHaptic(context)
                                txtErr.text = delRes.message
                                txtErr.visibility = View.VISIBLE
                            }
                            is RequestSubmitResult.Failed -> {
                                UiStyleHelper.performStampErrorHaptic(context)
                                txtErr.text = delRes.message
                                txtErr.visibility = View.VISIBLE
                            }
                        }
                    }
                }
            }
            cRow.addView(bNo, LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
            cRow.addView(bYes, LayoutParams(0, dp(44), 1f))
            confirmRoot.addView(cRow)
            confirmSheet.show()
        }

        if (activeState.canSave) {
            formBox.addView(btnSave, LayoutParams(LayoutParams.MATCH_PARENT, dp(46)))
        }
        if (activeState.canDelete) {
            formBox.addView(
                btnDelete,
                LayoutParams(LayoutParams.MATCH_PARENT, dp(42)).apply { topMargin = dp(8) }
            )
        }
    }

    activeFormJob = scope.launch {
        val minAllowedDate = if (!isEdit) {
            withContext(Dispatchers.IO) {
                ShiftDomainUtils.resolveFirstAllowedNewRequestDate(context)
            }
        } else {
            null
        }
        if (!dialog.isShowing) return@launch
        val effectivePreselectedDate = when {
            isEdit -> preselectedDate
            preselectedDate != null && minAllowedDate != null && preselectedDate.isBefore(minAllowedDate) -> minAllowedDate
            preselectedDate != null -> preselectedDate
            else -> minAllowedDate
        }
        val loaded = NumeronApiClient.fetchRequestFormState(
            context = context,
            requestId = requestId,
            preselectedDate = effectivePreselectedDate,
            preselectedTypeId = preselectedTypeId
        )
        if (!dialog.isShowing) return@launch
        if (loaded != null) {
            populateForm(loaded, minAllowedDate, effectivePreselectedDate)
        } else {
            loadingBox.visibility = View.GONE
            formBox.visibility = View.VISIBLE
            val (errBg, errBd, errFg) = UiStyleHelper.negativeColors(context)
            formBox.addView(
                TextView(context).apply {
                    text = if (en) "Could not load request form. Check connection and try again."
                    else "Toivelomakkeen lataus epäonnistui. Tarkista yhteys ja yritä uudelleen."
                    setTextColor(Color.parseColor(errFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setTypeface(null, Typeface.BOLD)
                    background = UiStyleHelper.hairlineBg(context, errBg, 12f, errBd)
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                }
            )
        }
    }
}
