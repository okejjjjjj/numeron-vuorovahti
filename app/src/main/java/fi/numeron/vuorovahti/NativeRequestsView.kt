package fi.numeron.vuorovahti

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.view.MotionEvent
import android.widget.EditText
import android.widget.Switch

class NativeRequestsView(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onRequestSaved: (() -> Unit)? = null
) : LinearLayout(context) {

    companion object {
        private val FMT_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")
        private val FMT_SHORT_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.")
        private val FMT_DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
        private val FMT_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    }

    private var currentFilter: String = "active"
    private var loadJob: Job? = null
    private var lastSessionEpoch: Long = -1L
    private var lastDemoMode: Boolean? = null
    private var lastRenderedItems: List<PersonRequestItem>? = null
    private var lastRenderedFilter: String? = null
    private var lastRenderedLangEn: Boolean? = null
    private var lastRenderedDemo: Boolean? = null
    private var lastRenderedThemeKey: String? = null
    private val memoryByFilter = mutableMapOf<String, Pair<List<PersonRequestItem>, Long>>()
    private var swipeDownX: Float = 0f
    private var swipeDownY: Float = 0f

    private val topLoadingBar: ProgressBar
    private val filterSegmentBar: UiStyleHelper.SlidingSegmentBar
    private val swipeRefresh: SwipeRefreshLayout
    private val txtTitle: TextView
    private val btnAdd: Button
    private val btnRefresh: ImageButton
    private val btnFilterActive: Button
    private val btnFilterOld: Button
    private val btnFilterRemoved: Button
    private val txtStatus: TextView
    private val listContainer: LinearLayout

    init {
        orientation = VERTICAL

        topLoadingBar = UiStyleHelper.createTopLoadingBar(context)
        addView(topLoadingBar, LayoutParams(LayoutParams.MATCH_PARENT, dp(2)))

        // Kehyksetön yläosa suoraan taustalla
        val headerArea = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(8))
        }

        val titleRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        txtTitle = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
            setTypeface(null, Typeface.BOLD)
        }
        titleRow.addView(txtTitle, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        btnRefresh = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setPadding(0, 0, 0, 0)
            contentDescription = "Päivitä"
            setOnClickListener {
                UiStyleHelper.animateRefreshSpin(it)
                loadRequests(forceNetwork = true, fromSwipe = false)
            }
        }
        titleRow.addView(
            btnRefresh,
            LayoutParams(dp(38), dp(38)).apply {
                marginEnd = dp(8)
            }
        )

        btnAdd = Button(context).apply {
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 99f)
            setPadding(dp(14), dp(4), dp(16), dp(4))
            minHeight = 0
            minimumHeight = dp(38)
            compoundDrawablePadding = dp(4)
            setCompoundDrawables(
                UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_plus, "#FFFFFF", 15),
                null,
                null,
                null
            )
            UiStyleHelper.attachPressScale(this)
            setOnClickListener { openNewRequest() }
        }
        titleRow.addView(btnAdd, LayoutParams(LayoutParams.WRAP_CONTENT, dp(38)))
        headerArea.addView(titleRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Yhtenäinen segmenttipalkki liukuvalla valintapillerillä
        filterSegmentBar = UiStyleHelper.SlidingSegmentBar(context, paddingDp = 4)

        btnFilterActive = makeFilterButton("active")
        btnFilterOld = makeFilterButton("old")
        btnFilterRemoved = makeFilterButton("removed")

        filterSegmentBar.addSegmentButton(btnFilterActive, heightDp = 34)
        filterSegmentBar.addSegmentButton(btnFilterOld, heightDp = 34)
        filterSegmentBar.addSegmentButton(btnFilterRemoved, heightDp = 34)
        headerArea.addView(
            filterSegmentBar,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10)
            }
        )

        txtStatus = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(2), dp(8), 0, 0)
            UiStyleHelper.applyTabularNums(this)
        }
        headerArea.addView(txtStatus, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        addView(headerArea, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        swipeRefresh = SwipeRefreshLayout(context).apply {
            setOnRefreshListener { loadRequests(forceNetwork = true, fromSwipe = true) }
        }

        val scroll = ScrollView(context).apply {
            isFillViewport = true
        }
        listContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(14), dp(2), dp(14), dp(14))
        }
        scroll.addView(listContainer, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        swipeRefresh.addView(scroll)
        addView(swipeRefresh, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        applyThemeColors(reRenderList = false)
    }

    fun applyThemeColors(reRenderList: Boolean = true) {
        val bg = UiStyleHelper.bgHex(context)
        val card = UiStyleHelper.cardHex(context)
        val headerBtn = UiStyleHelper.headerCellHex(context)
        val accent = UiStyleHelper.accentHex(context)
        val primaryColor = Color.parseColor(UiStyleHelper.textPrimaryHex(context))
        val mutedColor = Color.parseColor(UiStyleHelper.textMutedHex(context))

        setBackgroundColor(Color.parseColor(bg))
        topLoadingBar.indeterminateTintList = ColorStateList.valueOf(Color.parseColor(accent))
        UiStyleHelper.configureSwipeRefresh(swipeRefresh)
        txtTitle.setTextColor(primaryColor)
        txtStatus.setTextColor(mutedColor)
        filterSegmentBar.applyTheme(card)
        btnRefresh.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_refresh, accent))
        btnRefresh.background = UiStyleHelper.rippleHairlineBg(context, headerBtn, 99f, strokeHex = null)
        updateFilterStyles(animate = false)
        if (reRenderList) {
            lastRenderedItems?.let { renderRequestsIfChanged(it) }
        }
    }

    private fun makeFilterButton(filterKey: String): Button {
        return Button(context).apply {
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(dp(6), dp(2), dp(6), dp(2))
            minHeight = 0
            minimumHeight = dp(34)
            setOnClickListener {
                if (currentFilter != filterKey) {
                    UiStyleHelper.performTickHaptic(it)
                    currentFilter = filterKey
                    updateFilterStyles(animate = true)
                    loadRequests(forceNetwork = false, fromSwipe = false)
                }
            }
        }
    }

    fun onShow(forceNetwork: Boolean = false) {
        applyThemeColors(reRenderList = false)
        updateLocalizedLabels()
        loadRequests(forceNetwork = forceNetwork, fromSwipe = false)
    }

    fun refreshAfterWebEdit() {
        applyThemeColors(reRenderList = false)
        updateLocalizedLabels()
        loadRequests(forceNetwork = true, fromSwipe = false)
    }

    private fun updateLocalizedLabels() {
        val en = DemoModeHelper.isEnglish(context)
        txtTitle.text = if (en) "Requests" else "Toiveet"
        btnAdd.text = if (en) "Add" else "Lisää"
        btnFilterActive.text = if (en) "Active" else "Aktiiviset"
        btnFilterOld.text = if (en) "All / Old" else "Myös vanhat"
        btnFilterRemoved.text = if (en) "Removed" else "Poistetut"
    }

    private fun selectFilterBySwipe(targetFilter: String, sourceView: View) {
        if (targetFilter != currentFilter) {
            UiStyleHelper.performTickHaptic(sourceView)
            currentFilter = targetFilter
            updateFilterStyles(animate = true)
            loadRequests(forceNetwork = false, fromSwipe = false)
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                swipeDownX = ev.x
                swipeDownY = ev.y
            }
            MotionEvent.ACTION_UP -> {
                val dx = ev.x - swipeDownX
                val dy = ev.y - swipeDownY
                if (kotlin.math.abs(dx) > dp(64) && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.8f) {
                    val order = listOf("active", "old", "removed")
                    val idx = order.indexOf(currentFilter).coerceAtLeast(0)
                    val nextFilter = if (dx < 0f) {
                        order[(idx + 1).coerceAtMost(order.lastIndex)]
                    } else {
                        order[(idx - 1).coerceAtLeast(0)]
                    }
                    if (nextFilter != currentFilter) {
                        val cancelEv = MotionEvent.obtain(ev)
                        cancelEv.action = MotionEvent.ACTION_CANCEL
                        super.dispatchTouchEvent(cancelEv)
                        cancelEv.recycle()
                        selectFilterBySwipe(nextFilter, this)
                        return true
                    }
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun updateFilterStyles(animate: Boolean = false) {
        val idx = when (currentFilter) {
            "old" -> 1
            "removed" -> 2
            else -> 0
        }
        filterSegmentBar.selectIndex(idx, animate = animate)
    }

    private fun openNewRequest() {
        val en = DemoModeHelper.isEnglish(context)
        if (DemoModeHelper.isDemoEnabled(context)) {
            Toast.makeText(
                context,
                if (en) "Demo mode: Adding requests is disabled" else "Demotila: Toiveen lisäys ei ole käytössä demossa",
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
        openRequestFormSheet(requestId = null)
    }

    private fun formatStatusLine(count: Int, timestampMs: Long, isCache: Boolean, en: Boolean): String {
        val countPart = if (en) {
            if (count == 1) "1 request" else "$count requests"
        } else {
            if (count == 1) "1 toive" else "$count toivetta"
        }
        val timePart = UiStyleHelper.formatUpdatedLabel(context, timestampMs, isCache = isCache)
        return if (timePart.isNotEmpty()) "$countPart • $timePart" else countPart
    }

    private fun renderRequestsIfChanged(items: List<PersonRequestItem>, forceRender: Boolean = false) {
        val en = DemoModeHelper.isEnglish(context)
        val isDemo = DemoModeHelper.isDemoEnabled(context)
        val themeKey = UiStyleHelper.themeCacheKey(context)
        if (!forceRender &&
            items == lastRenderedItems &&
            currentFilter == lastRenderedFilter &&
            en == lastRenderedLangEn &&
            isDemo == lastRenderedDemo &&
            themeKey == lastRenderedThemeKey
        ) {
            return
        }
        lastRenderedItems = items
        lastRenderedFilter = currentFilter
        lastRenderedLangEn = en
        lastRenderedDemo = isDemo
        lastRenderedThemeKey = themeKey
        renderRequests(items)
    }

    private fun loadRequests(forceNetwork: Boolean, fromSwipe: Boolean = false) {
        val filter = currentFilter
        val en = DemoModeHelper.isEnglish(context)
        val isDemo = DemoModeHelper.isDemoEnabled(context)
        loadJob?.cancel()

        val epoch = SessionCookieStore.sessionEpoch
        if (epoch != lastSessionEpoch || lastDemoMode != isDemo) {
            lastSessionEpoch = epoch
            lastDemoMode = isDemo
            memoryByFilter.clear()
            lastRenderedItems = null
        }

        if (isDemo) {
            swipeRefresh.isRefreshing = false
            topLoadingBar.visibility = View.INVISIBLE
            txtStatus.text = if (en) "Demo mode" else "Demotila"
            val demoItems = DemoModeHelper.generateDemoRequests(context)
            renderRequestsIfChanged(if (filter == "removed") emptyList() else demoItems)
            return
        }

        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) {
            swipeRefresh.isRefreshing = false
            topLoadingBar.visibility = View.INVISIBLE
            txtStatus.text = if (en) "Set organization in Settings" else "Aseta organisaatio asetuksista"
            renderRequestsIfChanged(emptyList())
            return
        }

        val mem = memoryByFilter[filter]
        if (mem != null) {
            renderRequestsIfChanged(mem.first)
            if (!forceNetwork && (System.currentTimeMillis() - mem.second) < 45_000L) {
                swipeRefresh.isRefreshing = false
                topLoadingBar.visibility = View.INVISIBLE
                txtStatus.text = formatStatusLine(mem.first.size, mem.second, isCache = false, en = en)
                return
            }
        }

        loadJob = scope.launch {
            var cached: List<PersonRequestItem>? = mem?.first
            var cachedAtMs: Long = mem?.second ?: 0L

            if (cached == null) {
                val diskRes = withContext(Dispatchers.IO) {
                    val items = NumeronApiClient.loadCachedRequests(context, filter)
                    val savedMs = NumeronApiClient.getRequestsCacheSavedAtMs(context, filter)
                    items to savedMs
                }
                if (filter != currentFilter) return@launch
                cached = diskRes.first
                cachedAtMs = diskRes.second
                if (cached != null) {
                    renderRequestsIfChanged(cached)
                }
            }

            if (!fromSwipe) {
                topLoadingBar.visibility = View.VISIBLE
            }
            txtStatus.text = if (cached != null && !forceNetwork) {
                if (en) "Updating…" else "Päivitetään…"
            } else {
                if (en) "Loading requests…" else "Haetaan toiveita…"
            }

            val result = NumeronApiClient.fetchRequests(context, filter)
            if (filter != currentFilter) return@launch
            swipeRefresh.isRefreshing = false
            topLoadingBar.visibility = View.INVISIBLE

            if (result.items != null) {
                val nowMs = System.currentTimeMillis()
                if (!result.fromCache) {
                    memoryByFilter[filter] = result.items to nowMs
                }
                renderRequestsIfChanged(result.items)
                val tsMs = if (result.fromCache) {
                    if (cachedAtMs > 0L) cachedAtMs else withContext(Dispatchers.IO) {
                        NumeronApiClient.getRequestsCacheSavedAtMs(context, filter)
                    }
                } else {
                    nowMs
                }
                txtStatus.text = formatStatusLine(result.items.size, tsMs, isCache = result.fromCache, en = en)
            } else {
                txtStatus.text = result.errorMessage ?: (if (en) "Failed to load" else "Haku epäonnistui")
                if (cached == null) {
                    renderRequestsIfChanged(emptyList())
                }
            }
        }
    }

    private fun formatDateWithDow(date: LocalDate, en: Boolean, includeYear: Boolean = true): String {
        val dow = (if (en) ShiftDomainUtils.EN_WEEKDAYS else ShiftDomainUtils.FI_WEEKDAYS)[date.dayOfWeek.value - 1]
        val dStr = date.format(if (includeYear) FMT_DATE else FMT_SHORT_DATE)
        return "$dow $dStr"
    }

    private fun renderRequests(items: List<PersonRequestItem>) {
        listContainer.removeAllViews()
        val en = DemoModeHelper.isEnglish(context)
        val cardHex = UiStyleHelper.cardHex(context)
        val mutedColor = Color.parseColor(UiStyleHelper.textMutedHex(context))

        if (items.isEmpty()) {
            val emptyCard = TextView(context).apply {
                text = if (en) "No requests in this view." else "Ei toiveita tässä näkymässä."
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                gravity = Gravity.CENTER
                background = UiStyleHelper.cardCornerAccentBg(context, cardHex, 16f, UiStyleHelper.accentHex(context), strong = false)
                setPadding(dp(16), dp(26), dp(16), dp(26))
            }
            listContainer.addView(emptyCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            return
        }

        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        val isDemo = DemoModeHelper.isDemoEnabled(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = Color.parseColor(accentHex)
        val primaryColor = Color.parseColor(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = Color.parseColor(UiStyleHelper.textSecondaryHex(context))
        val posColors = UiStyleHelper.positiveColors(context)
        val warnColors = UiStyleHelper.warningColors(context)
        val negColors = UiStyleHelper.negativeColors(context)
        val infoColors = UiStyleHelper.infoColors(context)
        val posFgColor = Color.parseColor(posColors.third)
        val warnFgColor = Color.parseColor(warnColors.third)
        val negFgColor = Color.parseColor(negColors.third)
        val infoFgColor = Color.parseColor(infoColors.third)
        val systemZone = ZoneId.systemDefault()

        for (item in items) {
            val (badgeBg, badgeBorder, badgeFgColor) = when (item.statusCode) {
                50 -> Triple(posColors.first, posColors.second, posFgColor)
                40 -> Triple(warnColors.first, warnColors.second, warnFgColor)
                80 -> Triple(negColors.first, negColors.second, negFgColor)
                else -> Triple(infoColors.first, infoColors.second, infoFgColor)
            }
            val barAccentHex = when (item.statusCode) {
                50 -> "#22C55E"
                40 -> "#F59E0B"
                80 -> "#EF4444"
                else -> accentHex
            }

            val cardOuter = LinearLayout(context).apply {
                orientation = HORIZONTAL
                background = UiStyleHelper.rippleCardCornerAccentBg(
                    context = context,
                    fillHex = cardHex,
                    radiusDp = 16f,
                    accentHex = barAccentHex,
                    strong = true
                )
                setPadding(dp(15), dp(14), dp(15), dp(14))
                setOnClickListener {
                    if (isDemo) {
                        Toast.makeText(
                            context,
                            if (en) "Demo mode: Editing is disabled" else "Demotila: Muokkaus ei ole käytössä demossa",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else if (baseUrl.isNotBlank()) {
                        openRequestFormSheet(requestId = item.id)
                    }
                }
            }

            val cardBody = LinearLayout(context).apply {
                orientation = VERTICAL
            }

            val topRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val typeTv = TextView(context).apply {
                text = item.type
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                setTypeface(null, Typeface.BOLD)
            }
            topRow.addView(typeTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

            val statusTv = TextView(context).apply {
                text = item.statusDescription
                setTextColor(badgeFgColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                background = UiStyleHelper.hairlineBg(context, badgeBg, 99f, badgeBorder)
                setPadding(dp(10), dp(4), dp(10), dp(4))
            }
            topRow.addView(
                statusTv,
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(8)
                }
            )
            cardBody.addView(topRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            val dateLine = buildString {
                if (item.dateFrom != null) {
                    if (item.dateTo != null && item.dateTo != item.dateFrom) {
                        val sameYear = item.dateFrom.year == item.dateTo.year
                        append(formatDateWithDow(item.dateFrom, en, includeYear = !sameYear))
                        append(" – ")
                        append(formatDateWithDow(item.dateTo, en, includeYear = true))
                    } else {
                        append(formatDateWithDow(item.dateFrom, en, includeYear = true))
                    }
                }
                if (item.timeFromText.isNotEmpty() || item.timeToText.isNotEmpty()) {
                    if (isNotEmpty()) append("  •  ")
                    append(item.timeFromText)
                    if (item.timeToText.isNotEmpty()) {
                        append("–")
                        append(item.timeToText)
                    }
                }
                if (item.belongsToSeries) {
                    if (isNotEmpty()) append("  •  ")
                    append(if (en) "Recurring" else "Jatkuva")
                }
            }

            if (dateLine.isNotEmpty()) {
                cardBody.addView(
                    TextView(context).apply {
                        text = dateLine
                        setTextColor(accentColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        setTypeface(null, Typeface.BOLD)
                        setPadding(0, dp(6), 0, 0)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
            }

            if (item.info.isNotEmpty()) {
                cardBody.addView(
                    TextView(context).apply {
                        text = item.info
                        setTextColor(secondaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        setPadding(0, dp(4), 0, 0)
                    }
                )
            }

            val metaParts = mutableListOf<String>()
            if (item.approvedDateMs != null && item.approvedDateMs > 0L) {
                val dtStr = Instant.ofEpochMilli(item.approvedDateMs)
                    .atZone(systemZone)
                    .toLocalDateTime()
                    .format(FMT_DATE_TIME)
                metaParts.add(dtStr)
            }
            if (item.approvedBy.isNotEmpty()) {
                metaParts.add(item.approvedBy)
            }
            if (metaParts.isNotEmpty()) {
                cardBody.addView(
                    TextView(context).apply {
                        text = metaParts.joinToString(" • ")
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setPadding(0, dp(6), 0, 0)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
            }

            cardOuter.addView(cardBody, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            listContainer.addView(
                cardOuter,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(10)
                }
            )
        }
    }

    private fun getNewRequestBlockReason(targetDate: LocalDate, en: Boolean): String? =
        ShiftDomainUtils.getNewRequestBlockReason(context, targetDate, en)

    fun openRequestFormSheet(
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
                LocalDate.parse(activeState.dateFromText, FMT_DATE)
            } catch (_: Exception) {
                defaultAllowedDate
            }
            if (!isEdit && minAllowedDate != null && dateFrom.isBefore(minAllowedDate)) {
                dateFrom = defaultAllowedDate
            }
            var dateTo = try {
                LocalDate.parse(activeState.dateToText, FMT_DATE)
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
                                scope.launch {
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
            val fmtDmy = FMT_DATE
            val fmtHm = FMT_TIME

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
                        context,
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
                        context,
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
                    context,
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
                        context,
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
                scope.launch {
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
                        scope.launch {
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

        scope.launch {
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

    override fun onDetachedFromWindow() {
        loadJob?.cancel()
        listContainer.animate().cancel()
        super.onDetachedFromWindow()
    }

    private fun dp(value: Int): Int = UiStyleHelper.dp(context, value)
}
