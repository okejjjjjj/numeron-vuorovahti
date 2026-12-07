package fi.numeron.vuorovahti

import android.content.Context
import android.content.res.ColorStateList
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
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import android.view.MotionEvent
import android.view.ViewOutlineProvider
class NativeRequestsView(
    private val context: Context,
    internal val scope: CoroutineScope,
    internal val onRequestSaved: (() -> Unit)? = null
) : LinearLayout(context) {

    companion object {
        internal val FMT_DATE: DateTimeFormatter = ShiftDomainUtils.FMT_DATE_PADDED
        private val FMT_SHORT_DATE: DateTimeFormatter = ShiftDomainUtils.FMT_DAY_MONTH_PADDED
        private val FMT_DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
        internal val FMT_TIME: DateTimeFormatter = ShiftDomainUtils.FMT_TIME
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
    private val btnAdd: ImageButton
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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTypeface(null, Typeface.BOLD)
        }
        titleRow.addView(txtTitle, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        btnRefresh = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setPadding(0, 0, 0, 0)
            contentDescription = DemoModeHelper.str(context, R.string.cd_refresh)
            setOnClickListener {
                UiStyleHelper.animateRefreshSpin(it)
                loadRequests(forceNetwork = true, fromSwipe = false)
            }
        }
        titleRow.addView(
            btnRefresh,
            LayoutParams(dp(38), dp(38))
        )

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

        val listHost = FrameLayout(context)

        swipeRefresh = SwipeRefreshLayout(context).apply {
            setOnRefreshListener { loadRequests(forceNetwork = true, fromSwipe = true) }
        }

        val scroll = ScrollView(context).apply {
            isFillViewport = true
            clipToPadding = false
        }
        listContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(14), dp(2), dp(14), dp(88))
        }
        scroll.addView(listContainer, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        swipeRefresh.addView(scroll)
        listHost.addView(
            swipeRefresh,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )

        btnAdd = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = DemoModeHelper.str(context, R.string.ui_fb0e4405)
            setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_plus, "#FFFFFF", 22))
            background = UiStyleHelper.rippleGradientRoundedBg(context, "#259CE8", "#1368A3", 99f)
            elevation = dp(8).toFloat()
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            UiStyleHelper.attachPressScale(this)
            setOnClickListener { openNewRequest() }
        }
        listHost.addView(
            btnAdd,
            FrameLayout.LayoutParams(dp(56), dp(56), Gravity.BOTTOM or Gravity.END).apply {
                marginEnd = dp(16)
                bottomMargin = dp(16)
            }
        )

        addView(listHost, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        applyThemeColors(reRenderList = false)
    }

    fun applyThemeColors(reRenderList: Boolean = true) {
        val bg = UiStyleHelper.bgHex(context)
        val card = UiStyleHelper.cardHex(context)
        val headerBtn = UiStyleHelper.headerCellHex(context)
        val accent = UiStyleHelper.accentHex(context)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))

        setBackgroundColor(UiStyleHelper.parseColorCached(bg))
        topLoadingBar.indeterminateTintList = ColorStateList.valueOf(UiStyleHelper.parseColorCached(accent))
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
        val appCtx = context.applicationContext
        AppCoroutines.launchIo {
            NumeronRequestsApi.prefetchNewRequestFormTemplate(appCtx)
        }
    }

    fun refreshAfterWebEdit() {
        applyThemeColors(reRenderList = false)
        updateLocalizedLabels()
        loadRequests(forceNetwork = true, fromSwipe = false)
    }

    private fun updateLocalizedLabels() {
        txtTitle.text = DemoModeHelper.str(context, R.string.nav_requests)
        btnFilterActive.text = DemoModeHelper.str(context, R.string.ui_42ba9a75)
        btnFilterOld.text = DemoModeHelper.str(context, R.string.ui_257e3942)
        btnFilterRemoved.text = DemoModeHelper.str(context, R.string.ui_573b3088)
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
        if (DemoModeHelper.isDemoEnabled(context)) {
            Toast.makeText(
                context,
                DemoModeHelper.str(context, R.string.ui_68f7d08c),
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
        openRequestFormSheet(requestId = null)
    }

    private fun formatStatusLine(count: Int, timestampMs: Long, isCache: Boolean): String {
        val countPart = if (count == 1) {
            DemoModeHelper.str(context, R.string.req_count_one)
        } else {
            DemoModeHelper.str(context, R.string.req_count_many, count)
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
            txtStatus.text = DemoModeHelper.str(context, R.string.settings_org_preview_demo)
            val demoItems = DemoModeHelper.generateDemoRequests(context)
            renderRequestsIfChanged(if (filter == "removed") emptyList() else demoItems)
            return
        }

        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) {
            swipeRefresh.isRefreshing = false
            topLoadingBar.visibility = View.INVISIBLE
            txtStatus.text = DemoModeHelper.str(context, R.string.ui_100fa311)
            renderRequestsIfChanged(emptyList())
            return
        }

        val mem = memoryByFilter[filter]
        if (mem != null) {
            renderRequestsIfChanged(mem.first)
            if (!forceNetwork && (System.currentTimeMillis() - mem.second) < 45_000L) {
                swipeRefresh.isRefreshing = false
                topLoadingBar.visibility = View.INVISIBLE
                txtStatus.text = formatStatusLine(mem.first.size, mem.second, isCache = false)
                return
            }
        }

        loadJob = scope.launch {
            var cached: List<PersonRequestItem>? = mem?.first
            var cachedAtMs: Long = mem?.second ?: 0L

            if (cached == null) {
                val diskRes = withContext(Dispatchers.IO) {
                    val items = NumeronCacheStore.loadCachedRequests(context, filter)
                    val savedMs = NumeronCacheStore.getRequestsCacheSavedAtMs(context, filter)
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
                DemoModeHelper.str(context, R.string.ui_b5ccad75)
            } else {
                DemoModeHelper.str(context, R.string.ui_d241e9fb)
            }

            val result = NumeronRequestsApi.fetchRequests(context, filter)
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
                        NumeronCacheStore.getRequestsCacheSavedAtMs(context, filter)
                    }
                } else {
                    nowMs
                }
                txtStatus.text = formatStatusLine(result.items.size, tsMs, isCache = result.fromCache)
            } else {
                txtStatus.text = result.errorMessage ?: (DemoModeHelper.str(context, R.string.ui_c7b2d390))
                if (cached == null) {
                    renderRequestsIfChanged(emptyList())
                }
            }
        }
    }

    private fun formatDateWithDow(date: LocalDate, includeYear: Boolean = true): String {
        val dow = ShiftDomainUtils.getWeekdaysShort(context)[date.dayOfWeek.value - 1]
        val dStr = date.format(if (includeYear) FMT_DATE else FMT_SHORT_DATE)
        return "$dow $dStr"
    }

    private fun renderRequests(items: List<PersonRequestItem>) {
        listContainer.removeAllViews()
        val cardHex = UiStyleHelper.cardHex(context)
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))

        if (items.isEmpty()) {
            val emptyCard = TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.ui_e27aa8ff)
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
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val posColors = UiStyleHelper.positiveColors(context)
        val warnColors = UiStyleHelper.warningColors(context)
        val negColors = UiStyleHelper.negativeColors(context)
        val infoColors = UiStyleHelper.infoColors(context)
        val posFgColor = UiStyleHelper.parseColorCached(posColors.third)
        val warnFgColor = UiStyleHelper.parseColorCached(warnColors.third)
        val negFgColor = UiStyleHelper.parseColorCached(negColors.third)
        val infoFgColor = UiStyleHelper.parseColorCached(infoColors.third)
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
                            DemoModeHelper.str(context, R.string.ui_f64895e6),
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
                text = ShiftRequestsHelper.resolveStatusLabel(context, item)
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
                        append(formatDateWithDow(item.dateFrom, includeYear = !sameYear))
                        append(" – ")
                        append(formatDateWithDow(item.dateTo, includeYear = true))
                    } else {
                        append(formatDateWithDow(item.dateFrom, includeYear = true))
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
                    append(DemoModeHelper.str(context, R.string.ui_de11ad1c))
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

    internal fun getNewRequestBlockReason(targetDate: LocalDate): String? =
        ShiftDomainUtils.getNewRequestBlockReason(context, targetDate)

    fun openRequestFormSheet(
        requestId: Int? = null,
        preselectedDate: LocalDate? = null,
        preselectedTypeId: Int? = null
    ) = openRequestFormSheetInternal(requestId, preselectedDate, preselectedTypeId)

    override fun onDetachedFromWindow() {
        loadJob?.cancel()
        listContainer.animate().cancel()
        super.onDetachedFromWindow()
    }

    internal fun dp(value: Int): Int = UiStyleHelper.dp(context, value)
}
