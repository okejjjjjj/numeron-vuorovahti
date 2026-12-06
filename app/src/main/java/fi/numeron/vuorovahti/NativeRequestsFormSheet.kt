package fi.numeron.vuorovahti

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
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
    if (DemoModeHelper.isDemoEnabled(context)) {
        Toast.makeText(
            context,
            DemoModeHelper.str(context, R.string.ui_1d904340),
            Toast.LENGTH_SHORT
        ).show()
        return
    }
    val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
    if (baseUrl.isBlank()) {
        Toast.makeText(
            context,
            DemoModeHelper.str(context, R.string.ui_f1bb9f37),
            Toast.LENGTH_LONG
        ).show()
        return
    }

    val isEdit = requestId != null && requestId > 0
    val accentHex = UiStyleHelper.accentHex(context)
    val altBg = UiStyleHelper.cardAltHex(context)
    val btnBg = UiStyleHelper.headerCellHex(context)
    val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
    val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
    val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
    val accentColor = UiStyleHelper.parseColorCached(accentHex)

    val root = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(dp(20), dp(4), dp(20), dp(8))
    }

    root.addView(
        TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_c8caa66d)
            setTextColor(accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.06f
        }
    )
    val titleTv = TextView(context).apply {
        text = if (isEdit) {
            DemoModeHelper.str(context, R.string.ui_7011208c)
        } else {
            DemoModeHelper.str(context, R.string.ui_f6333976)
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
            text = DemoModeHelper.str(context, R.string.ui_1e846da7)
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
    var silentRefreshJob: Job? = null
    dialog.setOnDismissListener {
        activeFormJob?.cancel()
        activeFormJob = null
        silentRefreshJob?.cancel()
        silentRefreshJob = null
    }
    val btnClose = Button(context).apply {
        text = DemoModeHelper.str(context, R.string.ui_a4b30410)
        isAllCaps = false
        setTextColor(mutedColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        background = UiStyleHelper.rippleTransparentBg(context, 12f)
        setOnClickListener { dialog.dismiss() }
    }
    root.addView(btnClose, LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(6) })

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
        var editInfoRef: EditText? = null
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
                    text = ShiftRequestsHelper.resolveStatusLabelByCode(context, activeState.statusCode, activeState.statusText)
                    setTextColor(UiStyleHelper.parseColorCached(sFg))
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
                    setTextColor(UiStyleHelper.parseColorCached(iFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    background = UiStyleHelper.hairlineBg(context, iBg, 10f, iBd)
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                },
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) }
            )
        }

        // Toivetyyppi
        formBox.addView(makeLabel(DemoModeHelper.str(context, R.string.ui_13412fb8)))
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
            btnType.text = DemoModeHelper.str(context, R.string.ui_269f1819)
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
                    text = DemoModeHelper.str(context, R.string.ui_70843fd1)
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
                            val preservedInfo = editInfoRef?.text?.toString().orEmpty()
                            val fmtSwitchDmy = NativeRequestsView.FMT_DATE
                            val cachedTypeState = NumeronRequestsApi.getMemoryCachedNewRequestFormTemplate(
                                context = context,
                                preselectedDate = dateFrom,
                                preselectedTypeId = opt.id
                            )
                            if (cachedTypeState != null) {
                                val endStr = if (cachedTypeState.isOneDayOnly || dateTo.isBefore(dateFrom)) {
                                    dateFrom.format(fmtSwitchDmy)
                                } else {
                                    dateTo.format(fmtSwitchDmy)
                                }
                                populateForm(
                                    cachedTypeState.copy(
                                        dateFromText = dateFrom.format(fmtSwitchDmy),
                                        dateToText = endStr,
                                        infoText = preservedInfo
                                    ),
                                    minAllowedDate,
                                    dateFrom
                                )
                            } else {
                                formBox.visibility = View.GONE
                                loadingBox.visibility = View.VISIBLE
                                activeFormJob?.cancel()
                                activeFormJob = scope.launch {
                                    val diskCached = withContext(Dispatchers.IO) {
                                        NumeronRequestsApi.getCachedNewRequestFormTemplate(
                                            context = context,
                                            preselectedDate = dateFrom,
                                            preselectedTypeId = opt.id
                                        )
                                    }
                                    val reloaded = diskCached ?: NumeronRequestsApi.fetchRequestFormState(
                                        context = context,
                                        requestId = null,
                                        preselectedDate = dateFrom,
                                        preselectedTypeId = opt.id
                                    )
                                    if (!dialog.isShowing) return@launch
                                    if (reloaded != null) {
                                        val endStr = if (reloaded.isOneDayOnly || dateTo.isBefore(dateFrom)) {
                                            dateFrom.format(fmtSwitchDmy)
                                        } else {
                                            dateTo.format(fmtSwitchDmy)
                                        }
                                        populateForm(
                                            reloaded.copy(
                                                dateFromText = dateFrom.format(fmtSwitchDmy),
                                                dateToText = endStr,
                                                infoText = preservedInfo
                                            ),
                                            minAllowedDate,
                                            dateFrom
                                        )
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
                    text = DemoModeHelper.str(context, R.string.ui_7cd482c7)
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
        dateFromBox.addView(makeLabel(DemoModeHelper.str(context, R.string.ui_407d153f)))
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

        timeFromBox.addView(makeLabel(DemoModeHelper.str(context, R.string.ui_a0858a14)))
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
        dateToBox.addView(makeLabel(DemoModeHelper.str(context, R.string.ui_76f5966f)))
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

        timeToBox.addView(makeLabel(DemoModeHelper.str(context, R.string.ui_c145a307)))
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
        formBox.addView(makeLabel(DemoModeHelper.str(context, R.string.ui_07970f68)))
        val txtCounter = TextView(context).apply {
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(2), dp(4), 0, dp(8))
            UiStyleHelper.applyTabularNums(this)
        }
        val editInfo = EditText(context).apply {
            setText(activeState.infoText)
            hint = DemoModeHelper.str(context, R.string.ui_1bfe065f)
            setTextColor(if (activeState.canSave) primaryColor else mutedColor)
            setHintTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textHintHex(context)))
            textSize = 14f
            minLines = 2
            maxLines = 4
            gravity = Gravity.TOP or Gravity.START
            background = UiStyleHelper.hairlineBg(context, altBg, 12f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            isEnabled = activeState.canSave
        }
        editInfoRef = editInfo
        UiStyleHelper.attachCharCounter(editInfo, txtCounter, 255)
        formBox.addView(editInfo, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        formBox.addView(txtCounter, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val txtErr = TextView(context).apply {
            val (errBg, errBd, errFg) = UiStyleHelper.negativeColors(context)
            setTextColor(UiStyleHelper.parseColorCached(errFg))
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
            text = DemoModeHelper.str(context, R.string.ui_0cf2248b)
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
            text = DemoModeHelper.str(context, R.string.ui_99b6ea6d)
            isAllCaps = false
            setTextColor(UiStyleHelper.parseColorCached(negFg))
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
                val orderErr = DemoModeHelper.str(context, R.string.ui_bce20acd)
                UiStyleHelper.performStampErrorHaptic(context)
                txtErr.text = orderErr
                txtErr.visibility = View.VISIBLE
                return@setOnClickListener
            }
            if (!isEdit) {
                var blockMsg = getNewRequestBlockReason(dateFrom)
                if (blockMsg == null && effectiveEnd.isAfter(dateFrom)) {
                    var cursor = dateFrom.plusDays(1)
                    var guardDays = 0
                    while (!cursor.isAfter(effectiveEnd) && guardDays < 366) {
                        blockMsg = getNewRequestBlockReason(cursor)
                        if (blockMsg != null) break
                        cursor = cursor.plusDays(1)
                        guardDays++
                    }
                    if (blockMsg == null) {
                        blockMsg = getNewRequestBlockReason(effectiveEnd)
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
                val res = NumeronRequestsApi.submitRequestForm(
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
                            DemoModeHelper.str(context, R.string.ui_26c9814a),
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
                    text = DemoModeHelper.str(context, R.string.ui_be4a5692)
                    setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.negativeTextHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTypeface(null, Typeface.BOLD)
                    letterSpacing = 0.06f
                }
            )
            confirmRoot.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.ui_e417068c)
                    setTextColor(secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setPadding(0, dp(8), 0, dp(16))
                }
            )
            val confirmSheet = UiStyleHelper.createBottomSheetDialog(context, confirmRoot)
            val cRow = LinearLayout(context).apply { orientation = HORIZONTAL }
            val bNo = Button(context).apply {
                text = DemoModeHelper.str(context, R.string.ui_10cb154e)
                isAllCaps = false
                setTextColor(secondaryColor)
                background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
                setOnClickListener { confirmSheet.dismiss() }
            }
            val bYes = Button(context).apply {
                text = DemoModeHelper.str(context, R.string.ui_f8c6aad9)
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
                        val delRes = NumeronRequestsApi.submitRequestForm(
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
                                    DemoModeHelper.str(context, R.string.ui_7de7c34c),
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

    fun launchSilentTokenRefreshIfNeeded(targetDate: LocalDate?, typeId: Int?) {
        if (!NumeronRequestsApi.needsFormTokenRefresh(context)) return
        silentRefreshJob?.cancel()
        silentRefreshJob = scope.launch {
            try {
                NumeronRequestsApi.fetchRequestFormState(
                    context = context,
                    requestId = null,
                    preselectedDate = targetDate,
                    preselectedTypeId = typeId
                )
            } catch (_: Exception) {
            }
        }
    }

    val instantMinDate = if (!isEdit) ShiftDomainUtils.resolveFirstAllowedNewRequestDateFromMemory(context) else null
    val instantDate = when {
        isEdit -> preselectedDate
        preselectedDate != null && instantMinDate != null && preselectedDate.isBefore(instantMinDate) -> instantMinDate
        preselectedDate != null -> preselectedDate
        else -> instantMinDate
    }
    val memCachedNewForm = if (!isEdit && instantMinDate != null) {
        NumeronRequestsApi.getMemoryCachedNewRequestFormTemplate(
            context = context,
            preselectedDate = instantDate,
            preselectedTypeId = preselectedTypeId
        )
    } else {
        null
    }

    dialog.show()

    if (memCachedNewForm != null) {
        populateForm(memCachedNewForm, instantMinDate, instantDate)
        launchSilentTokenRefreshIfNeeded(instantDate, memCachedNewForm.selectedTypeId)
    } else {
        activeFormJob = scope.launch {
            val resolvedMinDate = if (!isEdit) {
                instantMinDate ?: withContext(Dispatchers.IO) {
                    ShiftDomainUtils.resolveFirstAllowedNewRequestDate(context)
                }
            } else {
                null
            }
            if (!dialog.isShowing) return@launch
            val resolvedDate = when {
                isEdit -> preselectedDate
                preselectedDate != null && resolvedMinDate != null && preselectedDate.isBefore(resolvedMinDate) -> resolvedMinDate
                preselectedDate != null -> preselectedDate
                else -> resolvedMinDate
            }
            if (!isEdit) {
                val diskCached = withContext(Dispatchers.IO) {
                    NumeronRequestsApi.getCachedNewRequestFormTemplate(
                        context = context,
                        preselectedDate = resolvedDate,
                        preselectedTypeId = preselectedTypeId
                    )
                }
                if (!dialog.isShowing) return@launch
                if (diskCached != null) {
                    populateForm(diskCached, resolvedMinDate, resolvedDate)
                    launchSilentTokenRefreshIfNeeded(resolvedDate, diskCached.selectedTypeId)
                    return@launch
                }
            }
            val loaded = NumeronRequestsApi.fetchRequestFormState(
                context = context,
                requestId = requestId,
                preselectedDate = resolvedDate,
                preselectedTypeId = preselectedTypeId
            )
            if (!dialog.isShowing) return@launch
            if (loaded != null) {
                populateForm(loaded, resolvedMinDate, resolvedDate)
            } else {
                loadingBox.visibility = View.GONE
                formBox.visibility = View.VISIBLE
                val (errBg, errBd, errFg) = UiStyleHelper.negativeColors(context)
                formBox.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.ui_42c00669)
                        setTextColor(UiStyleHelper.parseColorCached(errFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        setTypeface(null, Typeface.BOLD)
                        background = UiStyleHelper.hairlineBg(context, errBg, 12f, errBd)
                        setPadding(dp(14), dp(12), dp(14), dp(12))
                    }
                )
            }
        }
    }
}
