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
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.roundToInt
import java.time.format.DateTimeFormatter
import android.view.MotionEvent
import android.view.ViewOutlineProvider
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.os.Build
import android.text.TextUtils
import androidx.core.widget.doOnTextChanged
class NativeRequestsView(
    private val context: Context,
    internal val scope: CoroutineScope,
    internal val onRequestSaved: (() -> Unit)? = null,
    private val onOpenAppMenu: (() -> Unit)? = null
) : LinearLayout(context) {

    companion object {
        internal val FMT_DATE: DateTimeFormatter = ShiftDomainUtils.FMT_DATE_PADDED
        private val FMT_SHORT_DATE: DateTimeFormatter = ShiftDomainUtils.FMT_DAY_MONTH_PADDED
        private val FMT_DATE_TIME: DateTimeFormatter = ShiftDomainUtils.FMT_DATE_TIME_FULL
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
    private var searchQuery: String = ""
    private var statusFilterCode: Int? = null
    private var yearFilter: Int? = null
    private var typeFilter: String? = null

    private val btnSearch: ImageButton
    private val btnRefresh: ImageButton
    private val btnMenu: ImageButton
    private val btnFilterActive: Button
    private val btnFilterOld: Button
    private val txtStatus: TextView
    private val listContainer: LinearLayout
    private val isWideLand: Boolean = UiStyleHelper.isWideLandscape(context, 600)

    init {
        orientation = VERTICAL

        topLoadingBar = UiStyleHelper.createTopLoadingBar(context)
        addView(topLoadingBar, LayoutParams(LayoutParams.MATCH_PARENT, dp(2)))

        // Kehyksetön yläosa suoraan taustalla
        val headerArea = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(0, 0, 0, dp(if (isWideLand) 4 else 8))
        }

        val titleRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(10), 0)
        }

        txtTitle = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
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
            LayoutParams(dp(38), dp(38)).apply {
                marginEnd = dp(6)
            }
        )

        btnSearch = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setPadding(0, 0, 0, 0)
            contentDescription = DemoModeHelper.str(context, R.string.req_filter_title)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                openFilterSheet()
            }
        }
        titleRow.addView(
            btnSearch,
            LayoutParams(dp(38), dp(38))
        )

        btnMenu = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setPadding(0, 0, 0, 0)
            contentDescription = DemoModeHelper.str(context, R.string.cd_more_actions)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                onOpenAppMenu?.invoke()
            }
        }
        titleRow.addView(
            btnMenu,
            LayoutParams(dp(38), dp(38)).apply {
                marginStart = dp(6)
            }
        )

        headerArea.addView(titleRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Yhtenäinen segmenttipalkki liukuvalla valintapillerillä
        filterSegmentBar = UiStyleHelper.SlidingSegmentBar(context, paddingDp = 4)

        btnFilterActive = makeFilterButton("active")
        btnFilterOld = makeFilterButton("old")

        filterSegmentBar.addSegmentButton(btnFilterActive, heightDp = 34)
        filterSegmentBar.addSegmentButton(btnFilterOld, heightDp = 34)
        if (isWideLand) {
            val wideCenter = context.resources.configuration.screenWidthDp >= 720
            val segW = dp(if (wideCenter) 220 else 208)
            titleRow.addView(
                filterSegmentBar,
                1,
                LayoutParams(segW, LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(12)
                    marginEnd = dp(12)
                }
            )
            if (wideCenter) {
                titleRow.addView(View(context), 2, LayoutParams(0, 1, 1f))
            }
        } else {
            headerArea.addView(
                filterSegmentBar,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(10)
                    marginStart = dp(14)
                    marginEnd = dp(14)
                }
            )
        }

        txtStatus = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(16), dp(8), dp(14), 0)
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
            setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_plus, UiStyleHelper.onAccentTextHex(), 22))
            val (fabStart, fabEnd) = UiStyleHelper.fabGradient(context)
            background = UiStyleHelper.rippleGradientRoundedBg(context, fabStart, fabEnd, 99f)
            elevation = dp(12).toFloat()
            translationZ = dp(4).toFloat()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                outlineSpotShadowColor = UiStyleHelper.parseColorCached(UiStyleHelper.fabSpotShadowHex(context))
                outlineAmbientShadowColor = UiStyleHelper.parseColorCached(UiStyleHelper.fabAmbientShadowHex(context))
            }
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            UiStyleHelper.attachPressScale(this)
            setOnClickListener { openNewRequest() }
        }
        listHost.addView(
            btnAdd,
            FrameLayout.LayoutParams(dp(56), dp(56), Gravity.BOTTOM or Gravity.END).apply {
                marginEnd = dp(18)
                bottomMargin = dp(20)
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
        btnRefresh.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_refresh, UiStyleHelper.textSecondaryHex(context)))
        btnRefresh.background = UiStyleHelper.rippleHairlineBg(context, headerBtn, 99f, strokeHex = null)
        btnMenu.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_menu, UiStyleHelper.textSecondaryHex(context)))
        btnMenu.background = UiStyleHelper.rippleHairlineBg(context, headerBtn, 99f, strokeHex = null)
        val (fabStartHex, fabEndHex) = UiStyleHelper.fabGradient(context)
        btnAdd.background = UiStyleHelper.rippleGradientRoundedBg(
            context = context,
            startHex = fabStartHex,
            endHex = fabEndHex,
            radiusDp = 99f,
            strokeHex = UiStyleHelper.fabStrokeHex(context)
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            btnAdd.outlineSpotShadowColor = UiStyleHelper.parseColorCached(UiStyleHelper.fabSpotShadowHex(context))
            btnAdd.outlineAmbientShadowColor = UiStyleHelper.parseColorCached(UiStyleHelper.fabAmbientShadowHex(context))
        }
        updateSearchButtonStyle()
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
                    val slideDir = if (filterKey == "old") 1 else -1
                    currentFilter = filterKey
                    updateFilterStyles(animate = true)
                    animateFilterSlide(slideDir)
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
        btnMenu.contentDescription = DemoModeHelper.str(context, R.string.cd_more_actions)
        btnFilterActive.text = DemoModeHelper.str(context, R.string.ui_42ba9a75)
        btnFilterOld.text = DemoModeHelper.str(context, R.string.ui_257e3942)
    }

    private fun animateFilterSlide(direction: Int) {
        listContainer.animate().cancel()
        if (!UiStyleHelper.areAnimationsEnabled(context)) {
            listContainer.translationX = 0f
            listContainer.alpha = 1f
            return
        }
        val shift = dp(24).toFloat() * direction
        listContainer.translationX = shift
        listContainer.alpha = 0.35f
        listContainer.animate()
            .translationX(0f)
            .alpha(1f)
            .setDuration(150L)
            .start()
    }

    private fun selectFilterBySwipe(targetFilter: String, sourceView: View) {
        if (targetFilter != currentFilter) {
            UiStyleHelper.performTickHaptic(sourceView)
            val slideDir = if (targetFilter == "old") 1 else -1
            currentFilter = targetFilter
            updateFilterStyles(animate = true)
            animateFilterSlide(slideDir)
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
                    val order = listOf("active", "old")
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
            else -> 0
        }
        filterSegmentBar.selectIndex(idx, animate = animate)
    }

    private fun openNewRequest() {
        if (!DemoModeHelper.isDemoEnabled(context)) {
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
            val filteredDemo = partitionRequestsByDate(demoItems, filter)
            renderRequestsIfChanged(filteredDemo)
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
            val memPool = buildList {
                addAll(mem.first)
                memoryByFilter[if (filter == "old") "active" else "old"]?.first?.let { addAll(it) }
            }
            val partitionedMem = partitionRequestsByDate(memPool, filter)
            renderRequestsIfChanged(partitionedMem)
            if (!forceNetwork && (System.currentTimeMillis() - mem.second) < 45_000L) {
                swipeRefresh.isRefreshing = false
                topLoadingBar.visibility = View.INVISIBLE
                txtStatus.text = formatStatusLine(partitionedMem.size, mem.second, isCache = false)
                return
            }
        }

        loadJob = scope.launch {
            var cached: List<PersonRequestItem>? = mem?.first
            var cachedAtMs: Long = mem?.second ?: 0L

            if (cached == null) {
                val diskRes = withContext(Dispatchers.IO) {
                    val items = NumeronCacheStore.loadCachedRequests(context, filter)
                    val otherFilter = if (filter == "old") "active" else "old"
                    val otherItems = NumeronCacheStore.loadCachedRequests(context, otherFilter)
                    val savedMs = NumeronCacheStore.getRequestsCacheSavedAtMs(context, filter)
                    Triple(items, otherItems, savedMs)
                }
                if (filter != currentFilter) return@launch
                cached = diskRes.first
                cachedAtMs = diskRes.third
                val diskPrimary = diskRes.first
                if (diskPrimary != null) {
                    val diskPool = buildList {
                        addAll(diskPrimary)
                        diskRes.second?.let { addAll(it) }
                    }
                    renderRequestsIfChanged(partitionRequestsByDate(diskPool, filter))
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
                val mergedPool = buildList {
                    addAll(result.items)
                    memoryByFilter[if (filter == "old") "active" else "old"]?.first?.let { addAll(it) }
                }
                val partitioned = partitionRequestsByDate(mergedPool, filter)
                renderRequestsIfChanged(partitioned)
                val tsMs = if (result.fromCache) {
                    if (cachedAtMs > 0L) cachedAtMs else withContext(Dispatchers.IO) {
                        NumeronCacheStore.getRequestsCacheSavedAtMs(context, filter)
                    }
                } else {
                    nowMs
                }
                txtStatus.text = formatStatusLine(partitioned.size, tsMs, isCache = result.fromCache)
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

    private fun hasActiveRequestFilters(): Boolean =
        searchQuery.isNotBlank() || statusFilterCode != null || yearFilter != null || typeFilter != null

    private fun clearRequestFilters() {
        searchQuery = ""
        statusFilterCode = null
        yearFilter = null
        typeFilter = null
        updateSearchButtonStyle()
        lastRenderedItems?.let { renderRequests(it) }
    }

    private fun updateSearchButtonStyle() {
        val headerBtn = UiStyleHelper.headerCellHex(context)
        if (hasActiveRequestFilters()) {
            btnSearch.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_search, UiStyleHelper.onAccentTextHex()))
            btnSearch.background = UiStyleHelper.primaryButtonBg(context, 99f)
        } else {
            btnSearch.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_search, UiStyleHelper.textSecondaryHex(context)))
            btnSearch.background = UiStyleHelper.rippleHairlineBg(context, headerBtn, 99f, strokeHex = null)
        }
    }

    private fun partitionRequestsByDate(raw: List<PersonRequestItem>, filter: String): List<PersonRequestItem> =
        ShiftRequestsHelper.partitionRequestsByDate(raw, filter)

    private fun baseTabItems(rawItems: List<PersonRequestItem>): List<PersonRequestItem> =
        partitionRequestsByDate(rawItems, currentFilter)

    private fun applyRequestFilters(baseItems: List<PersonRequestItem>): List<PersonRequestItem> {
        val q = searchQuery.trim().lowercase()
        return baseItems.filter { item ->
            val okStatus = statusFilterCode == null ||
                ShiftRequestsHelper.resolveStatusCode(item.statusCode, item.statusDescription) == statusFilterCode
            val okYear = yearFilter == null ||
                item.dateFrom?.year == yearFilter ||
                item.dateTo?.year == yearFilter
            val okType = typeFilter == null || item.type.equals(typeFilter, ignoreCase = true)
            val okQuery = q.isEmpty() ||
                item.type.lowercase().contains(q) ||
                ShiftRequestsHelper.translateRequestTypeLabel(context, item.type).lowercase().contains(q) ||
                item.info.lowercase().contains(q) ||
                item.approvedBy.lowercase().contains(q) ||
                item.statusDescription.lowercase().contains(q)
            okStatus && okYear && okType && okQuery
        }
    }

    private fun openFilterSheet() {
        val baseItems = baseTabItems(lastRenderedItems.orEmpty())
        val accentHex = UiStyleHelper.accentHex(context)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val chipBg = UiStyleHelper.headerCellHex(context)

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(12))
        }

        val headerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headerRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.req_filter_title).uppercase()
                setTextColor(UiStyleHelper.parseColorCached(accentHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                letterSpacing = 0.06f
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        )
        val btnClearTop = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.req_filter_clear)
            isAllCaps = false
            setTextColor(UiStyleHelper.parseColorCached(accentHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, chipBg, 10f)
            setPadding(dp(12), dp(2), dp(12), dp(2))
            minHeight = 0
            minimumHeight = dp(32)
            visibility = if (hasActiveRequestFilters()) View.VISIBLE else View.GONE
        }
        headerRow.addView(btnClearTop, LayoutParams(LayoutParams.WRAP_CONTENT, dp(32)))
        root.addView(headerRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val editSearch = EditText(context).apply {
            hint = DemoModeHelper.str(context, R.string.req_filter_search_hint)
            setText(searchQuery)
            setSelection(searchQuery.length)
            setTextColor(primaryColor)
            setHintTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            isSingleLine = true
            background = UiStyleHelper.hairlineBg(context, UiStyleHelper.cardAltHex(context), 12f, UiStyleHelper.hairlineHex(context))
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        root.addView(
            editSearch,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }
        )

        fun addSectionLabel(textStr: String) {
            root.addView(
                TextView(context).apply {
                    text = textStr.uppercase()
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTypeface(typeface, Typeface.BOLD)
                    letterSpacing = 0.06f
                    setPadding(dp(2), dp(14), 0, dp(6))
                }
            )
        }

        val chipRefreshers = mutableListOf<() -> Unit>()
        fun notifyFiltersChanged() {
            updateSearchButtonStyle()
            btnClearTop.visibility = if (hasActiveRequestFilters()) View.VISIBLE else View.GONE
            chipRefreshers.forEach { it() }
            lastRenderedItems?.let { renderRequests(it) }
        }

        fun <T> addChipRow(options: List<Pair<T?, String>>, getSelected: () -> T?, onSelect: (T?) -> Unit) {
            val hsv = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
            val row = LinearLayout(context).apply { orientation = HORIZONTAL }
            val btns = mutableListOf<Pair<T?, Button>>()
            for ((value, label) in options) {
                val b = Button(context).apply {
                    text = label
                    isAllCaps = false
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setPadding(dp(12), dp(4), dp(12), dp(4))
                    minHeight = 0
                    minimumHeight = dp(34)
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        onSelect(value)
                        notifyFiltersChanged()
                    }
                }
                row.addView(b, LayoutParams(LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(8) })
                btns.add(value to b)
            }
            val refreshRow = {
                val sel = getSelected()
                for ((value, b) in btns) {
                    val active = (value == sel)
                    b.setTextColor(if (active) UiStyleHelper.onAccentColor() else secondaryColor)
                    b.setTypeface(b.typeface, if (active) Typeface.BOLD else Typeface.NORMAL)
                    b.background = if (active) {
                        UiStyleHelper.primaryButtonBg(context, 99f)
                    } else {
                        UiStyleHelper.rippleHairlineBg(context, chipBg, 99f)
                    }
                }
            }
            refreshRow()
            chipRefreshers.add(refreshRow)
            hsv.addView(row)
            root.addView(hsv, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }

        val allLabel = DemoModeHelper.str(context, R.string.req_filter_all)
        addSectionLabel(DemoModeHelper.str(context, R.string.req_filter_status))
        val statusOptions = mutableListOf<Pair<Int?, String>>(
            null to allLabel,
            10 to DemoModeHelper.str(context, R.string.req_status_pending),
            50 to DemoModeHelper.str(context, R.string.req_status_approved),
            80 to DemoModeHelper.str(context, R.string.req_status_rejected)
        )
        if (baseItems.any { ShiftRequestsHelper.resolveStatusCode(it.statusCode, it.statusDescription) == 40 }) {
            statusOptions.add(40 to DemoModeHelper.str(context, R.string.req_status_partial))
        }
        addChipRow(statusOptions, { statusFilterCode }, { statusFilterCode = it })

        val years = baseItems.mapNotNull { it.dateFrom?.year ?: it.dateTo?.year }.distinct().sortedDescending()
        if (years.isNotEmpty()) {
            addSectionLabel(DemoModeHelper.str(context, R.string.req_filter_year))
            val yearOptions = mutableListOf<Pair<Int?, String>>(null to allLabel)
            years.forEach { y -> yearOptions.add(y to y.toString()) }
            addChipRow(yearOptions, { yearFilter }, { yearFilter = it })
        }

        val types = baseItems.map { it.type.trim() }.filter { it.isNotEmpty() }.distinct().sorted()
        if (types.size > 1) {
            addSectionLabel(DemoModeHelper.str(context, R.string.req_filter_type))
            val typeOptions = mutableListOf<Pair<String?, String>>(null to allLabel)
            types.forEach { t -> typeOptions.add(t to ShiftRequestsHelper.translateRequestTypeLabel(context, t)) }
            addChipRow(typeOptions, { typeFilter }, { typeFilter = it })
        }

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root, accentHex = accentHex)

        editSearch.doOnTextChanged { s, _, _, _ ->
            searchQuery = s?.toString().orEmpty()
            notifyFiltersChanged()
        }

        btnClearTop.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            searchQuery = ""
            statusFilterCode = null
            yearFilter = null
            typeFilter = null
            editSearch.setText("")
            notifyFiltersChanged()
        }

        val btnDone = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.req_filter_done)
            isAllCaps = false
            setTextColor(UiStyleHelper.onAccentColor())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.primaryButtonBg(context, 12f)
            UiStyleHelper.attachPressScale(this)
            setOnClickListener { dialog.dismiss() }
        }
        root.addView(btnDone, LayoutParams(LayoutParams.MATCH_PARENT, dp(44)).apply { topMargin = dp(18) })
        dialog.show()
    }

    private fun renderRequests(rawItems: List<PersonRequestItem>) {
        val baseItems = baseTabItems(rawItems)
        val filteredActive = hasActiveRequestFilters()
        val items = if (filteredActive) applyRequestFilters(baseItems) else baseItems

        listContainer.removeAllViews()
        val cardHex = UiStyleHelper.cardHex(context)
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val filterAccentHex = UiStyleHelper.accentHex(context)

        if (filteredActive) {
            val bar = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = UiStyleHelper.hairlineBg(context, UiStyleHelper.cardAltHex(context), 12f, UiStyleHelper.hairlineHex(context))
                setPadding(dp(12), dp(8), dp(8), dp(8))
            }
            bar.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.req_filter_active_count, items.size, baseItems.size)
                    setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    UiStyleHelper.applyTabularNums(this)
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            )
            bar.addView(
                Button(context).apply {
                    text = DemoModeHelper.str(context, R.string.req_filter_clear)
                    isAllCaps = false
                    setTextColor(UiStyleHelper.parseColorCached(filterAccentHex))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTypeface(typeface, Typeface.BOLD)
                    background = UiStyleHelper.rippleHairlineBg(context, UiStyleHelper.headerCellHex(context), 8f)
                    setPadding(dp(10), dp(2), dp(10), dp(2))
                    minHeight = 0
                    minimumHeight = dp(30)
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        clearRequestFilters()
                    }
                },
                LayoutParams(LayoutParams.WRAP_CONTENT, dp(30))
            )
            listContainer.addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })
        }

        if (items.isEmpty()) {
            val emptyCard = LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = UiStyleHelper.cardCornerAccentBg(context, cardHex, 16f, filterAccentHex, strong = false)
                setPadding(dp(18), dp(24), dp(18), dp(24))
            }
            emptyCard.addView(
                TextView(context).apply {
                    text = if (filteredActive) {
                        DemoModeHelper.str(context, R.string.req_filter_no_matches)
                    } else {
                        DemoModeHelper.str(context, R.string.ui_e27aa8ff)
                    }
                    setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    gravity = Gravity.CENTER
                }
            )
            if (!filteredActive && currentFilter == "active") {
                emptyCard.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.req_empty_hint_active)
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        gravity = Gravity.CENTER
                        setPadding(0, dp(6), 0, 0)
                    }
                )
            }
            listContainer.addView(emptyCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            return
        }

        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        val isDemo = DemoModeHelper.isDemoEnabled(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val posColors = UiStyleHelper.positiveColors(context)
        val warnColors = UiStyleHelper.warningColors(context)
        val negColors = UiStyleHelper.negativeColors(context)
        val infoColors = UiStyleHelper.infoColors(context)
        val posFgColor = UiStyleHelper.parseColorCached(posColors.third)
        val warnFgColor = UiStyleHelper.parseColorCached(warnColors.third)
        val negFgColor = UiStyleHelper.parseColorCached(negColors.third)
        val infoFgColor = UiStyleHelper.parseColorCached(infoColors.third)
        val mutedHex = UiStyleHelper.textMutedHex(context)
        val systemZone = ZoneId.systemDefault()
        val fullMonths = DemoModeHelper.strArray(context, R.array.months_full)

        val monthGroups = LinkedHashMap<YearMonth?, MutableList<PersonRequestItem>>()
        for (item in items) {
            val ymKey = item.dateFrom?.let { YearMonth.from(it) }
            monthGroups.getOrPut(ymKey) { ArrayList() }.add(item)
        }
        val showGroupHeaders = monthGroups.size > 1 || (monthGroups.size == 1 && monthGroups.keys.first() != null)
        fun buildGroupHeaderRow(ymKey: YearMonth, groupItems: List<PersonRequestItem>, isFirstInCol: Boolean): LinearLayout {
            val monthName = fullMonths.getOrElse(ymKey.monthValue - 1) { "${ymKey.monthValue}" }
            val headerRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), if (isFirstInCol) dp(2) else dp(8), dp(4), dp(6))
            }
            headerRow.addView(
                TextView(context).apply {
                    text = "$monthName ${ymKey.year}".uppercase(DemoModeHelper.appLocale(context))
                    setTextColor(accentColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTypeface(typeface, Typeface.BOLD)
                    letterSpacing = 0.06f
                    UiStyleHelper.applyTabularNums(this)
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            )
            var gApp = 0
            var gPart = 0
            var gRej = 0
            for (gi in groupItems) {
                when (ShiftRequestsHelper.resolveStatusCode(gi.statusCode, gi.statusDescription)) {
                    50 -> gApp++
                    40 -> gPart++
                    80 -> gRej++
                }
            }
            val gDec = gApp + gPart + gRej
            if (gDec > 0 && statusFilterCode == null) {
                val gPct = (((gApp + gPart * 0.5) / gDec.toDouble()) * 100.0).roundToInt().coerceIn(0, 100)
                val (pBg, pBd, pFg) = when {
                    gPct >= 75 -> posColors
                    gPct >= 45 -> warnColors
                    else -> negColors
                }
                val pillTxt = if (gPart > 0) {
                    DemoModeHelper.str(context, R.string.req_hit_rate_pill_partial, gPct, gApp, gDec)
                } else {
                    DemoModeHelper.str(context, R.string.req_hit_rate_pill, gPct, gApp, gDec)
                }
                headerRow.addView(
                    TextView(context).apply {
                        text = pillTxt
                        setTextColor(UiStyleHelper.parseColorCached(pFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.hairlineBg(context, pBg, 99f, pBd)
                        setPadding(dp(8), dp(2), dp(8), dp(2))
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
            }
            return headerRow
        }

        fun buildRequestCard(item: PersonRequestItem): LinearLayout {
            val resolvedCode = ShiftRequestsHelper.resolveStatusCode(item.statusCode, item.statusDescription)
            val isPending = resolvedCode == 10
            val (badgeBg, badgeBorder, badgeFgColor) = when (resolvedCode) {
                50 -> Triple(posColors.first, posColors.second, posFgColor)
                40 -> Triple(warnColors.first, warnColors.second, warnFgColor)
                80 -> Triple(negColors.first, negColors.second, negFgColor)
                else -> Triple(infoColors.first, infoColors.second, infoFgColor)
            }
            val barAccentHex = UiStyleHelper.requestStatusAccentHex(context, resolvedCode)

            val cardOuter = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = if (isPending) {
                    UiStyleHelper.rippleCardCornerAccentBg(
                        context = context,
                        fillHex = cardHex,
                        radiusDp = 16f,
                        accentHex = barAccentHex,
                        strong = true
                    )
                } else {
                    UiStyleHelper.rippleHairlineBg(context, cardHex, 16f)
                }
                alpha = if (isPending) 1f else 0.88f
                setPadding(dp(14), dp(13), dp(12), dp(13))
                setOnClickListener {
                    if (isDemo || baseUrl.isNotBlank()) {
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

            val strongColor = UiStyleHelper.parseColorCached(UiStyleHelper.textStrongHex(context))
            val secondaryHex = UiStyleHelper.textSecondaryHex(context)

            val typeTv = TextView(context).apply {
                text = ShiftRequestsHelper.translateRequestTypeLabel(context, item.type)
                setTextColor(strongColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
                setTypeface(typeface, Typeface.BOLD)
                setLineSpacing(0f, 1.12f)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            topRow.addView(typeTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

            val statusTv = TextView(context).apply {
                text = ShiftRequestsHelper.resolveStatusLabel(context, item)
                setTextColor(badgeFgColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.hairlineBg(context, badgeBg, 99f, badgeBorder)
                setPadding(dp(10), dp(4), dp(10), dp(4))
            }
            topRow.addView(
                statusTv,
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(10)
                }
            )
            cardBody.addView(topRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            val dateText = buildString {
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
                if (item.belongsToSeries) {
                    if (isNotEmpty()) append("  •  ")
                    append(DemoModeHelper.str(context, R.string.ui_de11ad1c))
                }
            }

            if (dateText.isNotEmpty()) {
                cardBody.addView(
                    TextView(context).apply {
                        text = dateText
                        setTextColor(accentColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        gravity = Gravity.CENTER_VERTICAL
                        compoundDrawablePadding = dp(7)
                        setCompoundDrawables(
                            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_nav_shifts, accentHex, 14),
                            null,
                            null,
                            null
                        )
                        setPadding(0, dp(9), 0, 0)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
            }

            val timeText = buildString {
                if (item.timeFromText.isNotEmpty() || item.timeToText.isNotEmpty()) {
                    append(item.timeFromText)
                    if (item.timeToText.isNotEmpty()) {
                        append("–")
                        append(item.timeToText)
                    }
                }
            }

            if (timeText.isNotEmpty()) {
                cardBody.addView(
                    TextView(context).apply {
                        text = timeText
                        setTextColor(secondaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        setTypeface(typeface, Typeface.BOLD)
                        gravity = Gravity.CENTER_VERTICAL
                        compoundDrawablePadding = dp(7)
                        setCompoundDrawables(
                            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_nav_stamp, secondaryHex, 13),
                            null,
                            null,
                            null
                        )
                        setPadding(0, dp(5), 0, 0)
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
                        setPadding(0, dp(6), 0, 0)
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
                        alpha = 0.72f
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(0, dp(8), 0, 0)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
            }

            cardOuter.addView(cardBody, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            if (isDemo || baseUrl.isNotBlank()) {
                val chevron = ImageView(context).apply {
                    setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_small, mutedHex))
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                }
                cardOuter.addView(
                    chevron,
                    LayoutParams(dp(16), dp(16)).apply {
                        marginStart = dp(8)
                    }
                )
            }
            return cardOuter
        }

        if (isWideLand && monthGroups.size >= 2) {
            val colsRow = LinearLayout(context).apply { orientation = HORIZONTAL }
            val leftCol = LinearLayout(context).apply { orientation = VERTICAL }
            val rightCol = LinearLayout(context).apply { orientation = VERTICAL }
            var leftWeight = 0
            var rightWeight = 0
            var leftCount = 0
            var rightCount = 0
            for ((ymKey, groupItems) in monthGroups) {
                val targetCol = if (leftWeight <= rightWeight) leftCol else rightCol
                val isFirst = if (targetCol === leftCol) leftCount == 0 else rightCount == 0
                if (showGroupHeaders && ymKey != null) {
                    targetCol.addView(
                        buildGroupHeaderRow(ymKey, groupItems, isFirst),
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                    )
                }
                for (item in groupItems) {
                    targetCol.addView(
                        buildRequestCard(item),
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(9)
                        }
                    )
                }
                val estWeight = 1 + groupItems.size
                if (targetCol === leftCol) {
                    leftWeight += estWeight
                    leftCount++
                } else {
                    rightWeight += estWeight
                    rightCount++
                }
            }
            colsRow.addView(leftCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(12) })
            colsRow.addView(rightCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            listContainer.addView(colsRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        } else {
            var groupIdx = 0
            for ((ymKey, groupItems) in monthGroups) {
                if (showGroupHeaders && ymKey != null) {
                    listContainer.addView(
                        buildGroupHeaderRow(ymKey, groupItems, groupIdx == 0),
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                    )
                }
                groupIdx++
                if (isWideLand) {
                    var i = 0
                    while (i < groupItems.size) {
                        val pairRow = LinearLayout(context).apply { orientation = HORIZONTAL }
                        pairRow.addView(
                            buildRequestCard(groupItems[i]),
                            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                                marginEnd = dp(10)
                                bottomMargin = dp(9)
                            }
                        )
                        if (i + 1 < groupItems.size) {
                            pairRow.addView(
                                buildRequestCard(groupItems[i + 1]),
                                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                                    bottomMargin = dp(9)
                                }
                            )
                        } else {
                            pairRow.addView(View(context), LayoutParams(0, 1, 1f))
                        }
                        listContainer.addView(pairRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                        i += 2
                    }
                } else {
                    for (item in groupItems) {
                        listContainer.addView(
                            buildRequestCard(item),
                            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                                bottomMargin = dp(9)
                            }
                        )
                    }
                }
            }
        }
    }

    internal fun getNewRequestBlockReason(targetDate: LocalDate): String? =
        ShiftDomainUtils.getNewRequestBlockReason(context, targetDate)

    fun openRequestFormSheet(
        requestId: Int? = null,
        preselectedDate: LocalDate? = null,
        preselectedTypeId: Int? = null
    ) = openRequestFormSheetInternal(requestId, preselectedDate, preselectedTypeId)

    internal fun getCurrentFilter(): String = currentFilter

    internal fun restoreFilter(filter: String) {
        currentFilter = if (filter == "old") "old" else "active"
        updateFilterStyles(animate = false)
    }

    override fun onDetachedFromWindow() {
        loadJob?.cancel()
        listContainer.animate().cancel()
        super.onDetachedFromWindow()
    }

}
