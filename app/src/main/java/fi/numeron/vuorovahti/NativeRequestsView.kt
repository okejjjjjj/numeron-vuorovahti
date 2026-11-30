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
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class NativeRequestsView(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onOpenWebUrl: (url: String, title: String) -> Unit
) : LinearLayout(context) {

    companion object {
        private val FMT_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")
        private val FMT_SHORT_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.")
        private val FMT_DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
        private val FI_DOW = arrayOf("Ma", "Ti", "Ke", "To", "Pe", "La", "Su")
        private val EN_DOW = arrayOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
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

    private val topLoadingBar: ProgressBar
    private val filterSegmentBar: LinearLayout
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
            setOnClickListener { loadRequests(forceNetwork = true, fromSwipe = false) }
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

        // Yhtenäinen segmenttipalkki suodattimille
        filterSegmentBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }

        btnFilterActive = makeFilterButton("active")
        btnFilterOld = makeFilterButton("old")
        btnFilterRemoved = makeFilterButton("removed")

        filterSegmentBar.addView(btnFilterActive, LayoutParams(0, dp(34), 1f))
        filterSegmentBar.addView(btnFilterOld, LayoutParams(0, dp(34), 1f))
        filterSegmentBar.addView(btnFilterRemoved, LayoutParams(0, dp(34), 1f))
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
        filterSegmentBar.background = UiStyleHelper.hairlineBg(context, card, 12f)
        btnRefresh.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_refresh, accent))
        btnRefresh.background = UiStyleHelper.rippleHairlineBg(context, headerBtn, 99f, strokeHex = null)
        updateFilterStyles()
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
                    currentFilter = filterKey
                    updateFilterStyles()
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

    private fun updateFilterStyles() {
        val mutedColor = Color.parseColor(UiStyleHelper.textMutedHex(context))
        val pairs = listOf(
            "active" to btnFilterActive,
            "old" to btnFilterOld,
            "removed" to btnFilterRemoved
        )
        for ((key, btn) in pairs) {
            val selected = (key == currentFilter)
            btn.background = if (selected) {
                UiStyleHelper.rippleHairlineBg(context, "#1982C4", 9f, "#44FFFFFF", strokeHex = null)
            } else {
                UiStyleHelper.rippleTransparentBg(context, 9f)
            }
            btn.setTextColor(if (selected) Color.WHITE else mutedColor)
            btn.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
        }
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
        onOpenWebUrl("$baseUrl/PersonRequests/Edit", if (en) "New request" else "Uusi toive")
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
            val today = LocalDate.now()
            val demoItems = listOf(
                PersonRequestItem(
                    id = 1,
                    type = if (en) "Day off" else "Vapaapäivä",
                    dateFrom = today.plusDays(10),
                    dateTo = today.plusDays(10),
                    timeFromText = "",
                    timeToText = "",
                    info = if (en) "Family event" else "Perhejuhla",
                    statusCode = 50,
                    statusDescription = if (en) "Approved" else "Hyväksytty",
                    belongsToSeries = false,
                    approvedBy = "esimies@organisaatio.fi",
                    approvedDateMs = System.currentTimeMillis() - 3600_000L * 5
                ),
                PersonRequestItem(
                    id = 2,
                    type = if (en) "Morning shift" else "Aamuvuoro",
                    dateFrom = today.plusDays(14),
                    dateTo = today.plusDays(14),
                    timeFromText = "",
                    timeToText = "",
                    info = "",
                    statusCode = 10,
                    statusDescription = if (en) "Pending" else "Odottaa käsittelyä",
                    belongsToSeries = false,
                    approvedBy = "",
                    approvedDateMs = null
                )
            )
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
        val dow = (if (en) EN_DOW else FI_DOW)[date.dayOfWeek.value - 1]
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
                background = UiStyleHelper.hairlineBg(context, cardHex, 16f)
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
                background = UiStyleHelper.rippleHairlineBg(context, cardHex, 16f)
                setPadding(dp(12), dp(14), dp(16), dp(14))
                setOnClickListener {
                    if (isDemo) {
                        Toast.makeText(
                            context,
                            if (en) "Demo mode: Editing is disabled" else "Demotila: Muokkaus ei ole käytössä demossa",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else if (baseUrl.isNotBlank()) {
                        onOpenWebUrl("$baseUrl/PersonRequests/Edit/${item.id}", item.type)
                    }
                }
            }

            val accentBar = View(context).apply {
                background = UiStyleHelper.roundedBg(context, barAccentHex, barAccentHex, 99f, 0)
            }
            cardOuter.addView(
                accentBar,
                LayoutParams(dp(4), LayoutParams.MATCH_PARENT).apply {
                    marginEnd = dp(12)
                }
            )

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

    private fun dp(value: Int): Int = UiStyleHelper.dp(context, value)
}
