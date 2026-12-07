package fi.numeron.vuorovahti

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.jsoup.Jsoup
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import org.json.JSONArray
import java.io.File
import java.time.format.DateTimeFormatter

/**
 * Toiveiden listahaku, lomakkeen parsinta ja tallennus (/PersonRequests).
 * Erotettu NumeronApiClient.kt-tiedostosta.
 */
internal object NumeronRequestsApi {

    private const val PREFS_NAME = "NumeronPrefs"
    private const val FORM_TEMPLATE_CACHE_FILE = "vv_request_form_templates.json"
    private const val FORM_TOKEN_TTL_MS = 5L * 60_000L
    private const val PREFETCH_COOLDOWN_MS = 10L * 60_000L

    private val DOTNET_DATE_REGEX = Regex("/Date\\((-?\\d+)\\)/")
    private val US_DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("MM/dd/yyyy")
    private val ISO_DATE_PREFIX_REGEX = Regex("^(\\d{4}-\\d{2}-\\d{2})")

    private val formCacheLock = Any()
    private var cachedFormBaseUrl: String = ""
    private var cachedDefaultTypeId: Int = 0
    private val cachedTemplatesByType = LinkedHashMap<Int, RequestFormState>()
    private var cachedVerificationToken: String = ""
    private var cachedTokenFetchedAtMs: Long = 0L
    private var lastPrefetchMs: Long = 0L
    private var diskTemplateLoadedForUrl: String? = null

    private fun templateCacheFile(context: Context): File =
        File(context.applicationContext.cacheDir, FORM_TEMPLATE_CACHE_FILE)

    fun clearFormTemplateCache(context: Context) {
        synchronized(formCacheLock) {
            cachedFormBaseUrl = ""
            cachedDefaultTypeId = 0
            cachedTemplatesByType.clear()
            cachedVerificationToken = ""
            cachedTokenFetchedAtMs = 0L
            lastPrefetchMs = 0L
            diskTemplateLoadedForUrl = null
        }
        try {
            templateCacheFile(context).delete()
        } catch (_: Exception) {
        }
    }

    private fun serializeTemplatesLocked(baseUrl: String): String {
        val root = JSONObject()
        root.put("baseUrl", baseUrl)
        root.put("defaultTypeId", cachedDefaultTypeId)
        val arr = JSONArray()
        for (tpl in cachedTemplatesByType.values) {
            val obj = JSONObject()
            obj.put("actionUrl", tpl.actionUrl)
            val hfObj = JSONObject()
            for ((k, v) in tpl.hiddenFields) {
                if (!k.equals("__RequestVerificationToken", ignoreCase = true)) {
                    hfObj.put(k, v)
                }
            }
            obj.put("hiddenFields", hfObj)
            val typesArr = JSONArray()
            for (opt in tpl.requestTypes) {
                typesArr.put(JSONObject().put("id", opt.id).put("label", opt.label))
            }
            obj.put("requestTypes", typesArr)
            obj.put("selectedTypeId", tpl.selectedTypeId)
            obj.put("isTypeReadOnly", tpl.isTypeReadOnly)
            obj.put("isFullDay", tpl.isFullDay)
            obj.put("showFullDaySwitch", tpl.showFullDaySwitch)
            obj.put("isFullDayOnly", tpl.isFullDayOnly)
            obj.put("isOneDayOnly", tpl.isOneDayOnly)
            obj.put("isDateToReadOnly", tpl.isDateToReadOnly)
            obj.put("isTimeFromReadOnly", tpl.isTimeFromReadOnly)
            obj.put("isTimeToReadOnly", tpl.isTimeToReadOnly)
            obj.put("timeFromText", tpl.timeFromText)
            obj.put("timeToText", tpl.timeToText)
            obj.put("setupMessage", tpl.setupMessage)
            obj.put("paymentLockMessage", tpl.paymentLockMessage)
            obj.put("canSave", tpl.canSave)
            arr.put(obj)
        }
        root.put("templates", arr)
        return root.toString()
    }

    private fun ensureDiskTemplatesLoadedLocked(context: Context, baseUrl: String) {
        if (diskTemplateLoadedForUrl == baseUrl) return
        diskTemplateLoadedForUrl = baseUrl
        val file = templateCacheFile(context)
        if (!file.exists()) return
        try {
            val raw = file.readText(Charsets.UTF_8)
            if (raw.isBlank()) return
            val root = JSONObject(raw)
            if (root.optString("baseUrl") != baseUrl) return
            val arr = root.optJSONArray("templates") ?: return
            if (cachedFormBaseUrl != baseUrl) {
                cachedFormBaseUrl = baseUrl
                cachedTemplatesByType.clear()
                cachedVerificationToken = ""
                cachedTokenFetchedAtMs = 0L
            }
            val diskDefault = root.optInt("defaultTypeId", 0)
            if (cachedDefaultTypeId == 0 && diskDefault > 0) {
                cachedDefaultTypeId = diskDefault
            }
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val typeId = obj.optInt("selectedTypeId", 0)
                if (typeId <= 0 || cachedTemplatesByType.containsKey(typeId)) continue
                val hf = LinkedHashMap<String, String>()
                val hfObj = obj.optJSONObject("hiddenFields")
                if (hfObj != null) {
                    val keys = hfObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        if (!k.equals("__RequestVerificationToken", ignoreCase = true)) {
                            hf[k] = hfObj.optString(k, "")
                        }
                    }
                }
                val types = mutableListOf<RequestTypeOption>()
                val typesArr = obj.optJSONArray("requestTypes")
                if (typesArr != null) {
                    for (j in 0 until typesArr.length()) {
                        val tObj = typesArr.optJSONObject(j) ?: continue
                        val id = tObj.optInt("id", 0)
                        val label = tObj.optString("label", "")
                        if (id > 0 && label.isNotEmpty()) {
                            types.add(RequestTypeOption(id, label))
                        }
                    }
                }
                if (types.isEmpty()) continue
                cachedTemplatesByType[typeId] = RequestFormState(
                    actionUrl = obj.optString("actionUrl", "/PersonRequests/Edit"),
                    hiddenFields = hf,
                    rowId = 0,
                    statusCode = 10,
                    statusText = "",
                    requestTypes = types,
                    selectedTypeId = typeId,
                    isTypeReadOnly = obj.optBoolean("isTypeReadOnly", false),
                    isFullDay = obj.optBoolean("isFullDay", true),
                    showFullDaySwitch = obj.optBoolean("showFullDaySwitch", false),
                    isFullDayOnly = obj.optBoolean("isFullDayOnly", false),
                    isOneDayOnly = obj.optBoolean("isOneDayOnly", false),
                    isDateToReadOnly = obj.optBoolean("isDateToReadOnly", false),
                    isTimeFromReadOnly = obj.optBoolean("isTimeFromReadOnly", false),
                    isTimeToReadOnly = obj.optBoolean("isTimeToReadOnly", false),
                    dateFromText = "",
                    timeFromText = obj.optString("timeFromText", "08:00"),
                    dateToText = "",
                    timeToText = obj.optString("timeToText", "16:00"),
                    infoText = "",
                    setupMessage = obj.optString("setupMessage", ""),
                    paymentLockMessage = obj.optString("paymentLockMessage", ""),
                    canSave = obj.optBoolean("canSave", true),
                    canDelete = false
                )
            }
        } catch (_: Exception) {
        }
    }

    private fun saveFormTemplate(
        context: Context,
        baseUrl: String,
        state: RequestFormState,
        isDefaultType: Boolean
    ) {
        if (state.rowId != 0 || state.requestTypes.isEmpty() || !state.canSave) return
        val serialized: String = synchronized(formCacheLock) {
            if (cachedFormBaseUrl != baseUrl) {
                cachedFormBaseUrl = baseUrl
                cachedDefaultTypeId = 0
                cachedTemplatesByType.clear()
                cachedVerificationToken = ""
                cachedTokenFetchedAtMs = 0L
                diskTemplateLoadedForUrl = baseUrl
            }
            val token = state.hiddenFields["__RequestVerificationToken"].orEmpty()
            if (token.isNotBlank()) {
                cachedVerificationToken = token
                cachedTokenFetchedAtMs = System.currentTimeMillis()
            }
            val cleanHidden = LinkedHashMap<String, String>()
            for ((k, v) in state.hiddenFields) {
                if (!k.equals("__RequestVerificationToken", ignoreCase = true)) {
                    cleanHidden[k] = v
                }
            }
            val template = state.copy(
                hiddenFields = cleanHidden,
                rowId = 0,
                statusCode = 10,
                statusText = "",
                dateFromText = "",
                dateToText = "",
                infoText = "",
                canDelete = false
            )
            if (template.selectedTypeId > 0) {
                cachedTemplatesByType[template.selectedTypeId] = template
                if (isDefaultType || cachedDefaultTypeId == 0) {
                    cachedDefaultTypeId = template.selectedTypeId
                }
            }
            serializeTemplatesLocked(baseUrl)
        }
        try {
            ShiftDomainUtils.writeFileAtomically(templateCacheFile(context), serialized)
        } catch (_: Exception) {
        }
    }

    fun preloadFormTemplatesFromDisk(context: Context) {
        if (DemoModeHelper.isDemoEnabled(context)) return
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) return
        synchronized(formCacheLock) {
            ensureDiskTemplatesLoadedLocked(context, baseUrl)
        }
    }

    private fun buildFromTemplateLocked(
        tpl: RequestFormState,
        preselectedDate: LocalDate?
    ): RequestFormState {
        val hf = LinkedHashMap(tpl.hiddenFields)
        if (cachedVerificationToken.isNotBlank()) {
            hf["__RequestVerificationToken"] = cachedVerificationToken
        }
        val dateStr = preselectedDate?.format(ShiftDomainUtils.FMT_DATE_PADDED).orEmpty()
        return tpl.copy(
            hiddenFields = hf,
            rowId = 0,
            statusCode = 10,
            statusText = "",
            dateFromText = dateStr,
            dateToText = dateStr,
            infoText = "",
            canDelete = false
        )
    }

    fun getMemoryCachedNewRequestFormTemplate(
        context: Context,
        preselectedDate: LocalDate? = null,
        preselectedTypeId: Int? = null
    ): RequestFormState? {
        if (DemoModeHelper.isDemoEnabled(context)) return null
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank() || BackgroundAuthHelper.isCredentialBlocked(context)) return null
        return synchronized(formCacheLock) {
            if (cachedFormBaseUrl != baseUrl || cachedTemplatesByType.isEmpty()) return@synchronized null
            val tpl = if (preselectedTypeId != null && preselectedTypeId > 0) {
                cachedTemplatesByType[preselectedTypeId]
            } else {
                cachedTemplatesByType[cachedDefaultTypeId] ?: cachedTemplatesByType.values.firstOrNull()
            } ?: return@synchronized null
            buildFromTemplateLocked(tpl, preselectedDate)
        }
    }

    fun getCachedNewRequestFormTemplate(
        context: Context,
        preselectedDate: LocalDate? = null,
        preselectedTypeId: Int? = null
    ): RequestFormState? {
        if (DemoModeHelper.isDemoEnabled(context)) return null
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank() || BackgroundAuthHelper.isCredentialBlocked(context)) return null
        return synchronized(formCacheLock) {
            ensureDiskTemplatesLoadedLocked(context, baseUrl)
            if (cachedFormBaseUrl != baseUrl || cachedTemplatesByType.isEmpty()) return@synchronized null
            val tpl = if (preselectedTypeId != null && preselectedTypeId > 0) {
                cachedTemplatesByType[preselectedTypeId]
            } else {
                cachedTemplatesByType[cachedDefaultTypeId] ?: cachedTemplatesByType.values.firstOrNull()
            } ?: return@synchronized null
            buildFromTemplateLocked(tpl, preselectedDate)
        }
    }

    fun needsFormTokenRefresh(context: Context): Boolean {
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) return false
        return synchronized(formCacheLock) {
            cachedFormBaseUrl != baseUrl ||
                cachedVerificationToken.isBlank() ||
                (System.currentTimeMillis() - cachedTokenFetchedAtMs) > FORM_TOKEN_TTL_MS
        }
    }

    suspend fun prefetchNewRequestFormTemplate(context: Context) {
        val appCtx = context.applicationContext
        if (DemoModeHelper.isDemoEnabled(appCtx)) return
        val baseUrl = UrlNormalizer.getSavedBaseUrl(appCtx)
        if (baseUrl.isBlank() || BackgroundAuthHelper.isCredentialBlocked(appCtx)) return
        val shouldFetch = synchronized(formCacheLock) {
            ensureDiskTemplatesLoadedLocked(appCtx, baseUrl)
            val now = System.currentTimeMillis()
            val hasFresh = cachedFormBaseUrl == baseUrl &&
                cachedTemplatesByType.isNotEmpty() &&
                cachedVerificationToken.isNotBlank() &&
                (now - cachedTokenFetchedAtMs) <= FORM_TOKEN_TTL_MS
            if (hasFresh) {
                false
            } else if (cachedTemplatesByType.isNotEmpty() && (now - lastPrefetchMs) < PREFETCH_COOLDOWN_MS && cachedVerificationToken.isNotBlank()) {
                false
            } else {
                lastPrefetchMs = now
                true
            }
        }
        if (shouldFetch) {
            try {
                fetchRequestFormState(
                    context = appCtx,
                    requestId = null,
                    preselectedDate = null,
                    preselectedTypeId = null
                )
            } catch (_: Exception) {
            }
        }
    }

    private fun parseRequestFormHtml(html: String, fallbackUrl: String): RequestFormState? {
        val doc = Jsoup.parse(html)
        if (doc.selectFirst("#LoginForm") != null) return null
        val form = doc.selectFirst("form[action*=/PersonRequests/Edit], form") ?: return null

        val actionUrl = form.attr("action").trim().ifEmpty { fallbackUrl }
        val hiddenFields = LinkedHashMap<String, String>()
        form.select("input[type=hidden]").forEach { inp ->
            val name = inp.attr("name").trim()
            if (name.isNotEmpty()) {
                hiddenFields[name] = inp.attr("value")
            }
        }

        val rowId = hiddenFields["RowId"]?.toIntOrNull() ?: 0
        val statusCode = hiddenFields["Status"]?.toIntOrNull() ?: 10

        val statusPrimary = NumeronApiClient.normalizeSpaces(doc.selectFirst(".status-panel .status-primary-content")?.text())
        val statusSecondary = NumeronApiClient.normalizeSpaces(doc.selectFirst(".status-panel .status-secondary-content")?.text())
        val statusText = listOf(statusPrimary, statusSecondary).filter { it.isNotEmpty() }.joinToString(" • ")

        val typeSelect = form.selectFirst("#PersonRequestTypeId")
        val isTypeReadOnly = typeSelect?.hasAttr("readonly") == true || typeSelect?.hasAttr("disabled") == true
        val requestTypes = mutableListOf<RequestTypeOption>()
        var selectedTypeId = 0
        typeSelect?.select("option")?.forEach { opt ->
            val id = opt.attr("value").trim().toIntOrNull() ?: 0
            val label = NumeronApiClient.normalizeSpaces(opt.text())
            if (id > 0 && label.isNotEmpty()) {
                requestTypes.add(RequestTypeOption(id, label))
                if (opt.hasAttr("selected")) {
                    selectedTypeId = id
                }
            }
        }
        if (selectedTypeId == 0) {
            selectedTypeId = doc.selectFirst("script[id='PersonRequestData.js']")?.attr("data-type-rowid")?.toIntOrNull()
                ?: requestTypes.firstOrNull()?.id
                ?: 0
        }

        val dataScript = doc.selectFirst("script[id='PersonRequestData.js']")
        val isFullDayOnly = dataScript?.attr("data-type-fulldayonly")?.equals("True", ignoreCase = true) == true
        val isOneDayOnly = dataScript?.attr("data-type-onedayonly")?.equals("True", ignoreCase = true) == true
        val setupFullDayOn = dataScript?.attr("data-setup-fulldayswitchbuttonon")?.equals("True", ignoreCase = true) == true
        val setupFullDayCss = dataScript?.attr("data-setup-fulldayswitchbuttoncssclass").orEmpty()
        val setupTimeFromRo = dataScript?.attr("data-setup-timefromreadonly")?.equals("True", ignoreCase = true) == true
        val setupDateToRo = dataScript?.attr("data-setup-datetoreadonly")?.equals("True", ignoreCase = true) == true
        val setupTimeToRo = dataScript?.attr("data-setup-timetoreadonly")?.equals("True", ignoreCase = true) == true
        val setupMessage = NumeronApiClient.normalizeSpaces(dataScript?.attr("data-setup-message"))
        val paymentLockMessage = NumeronApiClient.normalizeSpaces(dataScript?.attr("data-payment-lockmessage"))

        val fullDayContainerHidden = form.selectFirst("#FullDaySwitchContainer")?.hasClass("hidden") == true
        val fullDaySwitchEl = form.selectFirst("#FullDaySwitch")
        val isFullDay = isFullDayOnly ||
            setupFullDayOn ||
            hiddenFields["FullDayStatusInView"]?.equals("True", ignoreCase = true) == true ||
            fullDaySwitchEl?.hasClass("active") == true

        val showFullDaySwitch = !isFullDayOnly &&
            !fullDayContainerHidden &&
            !setupFullDayCss.contains("hidden", ignoreCase = true)

        val dateFromInput = form.selectFirst("#DateFromInput")
        val timeFromInput = form.selectFirst("#TimeFromInput")
        val dateToInput = form.selectFirst("#DateToInput")
        val timeToInput = form.selectFirst("#TimeToInput")
        val infoArea = form.selectFirst("#InfoTextArea")

        val dateFromText = dateFromInput?.attr("value")?.trim().orEmpty()
        val rawTimeFrom = timeFromInput?.attr("value")?.trim().orEmpty()
        val dateToText = dateToInput?.attr("value")?.trim().orEmpty()
        val rawTimeTo = timeToInput?.attr("value")?.trim().orEmpty()

        fun trimSeconds(t: String): String {
            val parts = t.split(":")
            return if (parts.size >= 2) "${parts[0].padStart(2, '0')}:${parts[1].padStart(2, '0')}" else t
        }

        val isDateToReadOnly = isOneDayOnly || setupDateToRo || dateToInput?.hasAttr("readonly") == true
        val isTimeFromReadOnly = setupTimeFromRo || timeFromInput?.hasAttr("readonly") == true
        val isTimeToReadOnly = setupTimeToRo || timeToInput?.hasAttr("readonly") == true

        val saveBtn = form.selectFirst("#SaveSingleRequestBtn")
        val removeBtn = form.selectFirst("#RemoveSingleRequestBtn")
        val canSave = saveBtn != null && !saveBtn.hasClass("disabled") && !isTypeReadOnly
        val canDelete = rowId > 0 && removeBtn != null && !removeBtn.hasClass("hidden") && !removeBtn.hasClass("disabled")

        return RequestFormState(
            actionUrl = actionUrl,
            hiddenFields = hiddenFields,
            rowId = rowId,
            statusCode = statusCode,
            statusText = statusText,
            requestTypes = requestTypes,
            selectedTypeId = selectedTypeId,
            isTypeReadOnly = isTypeReadOnly,
            isFullDay = isFullDay,
            showFullDaySwitch = showFullDaySwitch,
            isFullDayOnly = isFullDayOnly,
            isOneDayOnly = isOneDayOnly,
            isDateToReadOnly = isDateToReadOnly,
            isTimeFromReadOnly = isTimeFromReadOnly,
            isTimeToReadOnly = isTimeToReadOnly,
            dateFromText = dateFromText,
            timeFromText = trimSeconds(rawTimeFrom).ifEmpty { "08:00" },
            dateToText = dateToText.ifEmpty { dateFromText },
            timeToText = trimSeconds(rawTimeTo).ifEmpty { "16:00" },
            infoText = infoArea?.text().orEmpty(),
            setupMessage = setupMessage,
            paymentLockMessage = paymentLockMessage,
            canSave = canSave,
            canDelete = canDelete
        )
    }

    suspend fun fetchRequestFormState(
        context: Context,
        requestId: Int? = null,
        preselectedDate: LocalDate? = null,
        preselectedTypeId: Int? = null
    ): RequestFormState? = withContext(Dispatchers.IO) {
        if (DemoModeHelper.isDemoEnabled(context)) return@withContext null
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank() || BackgroundAuthHelper.isCredentialBlocked(context)) return@withContext null

        val targetUrl = if (requestId != null && requestId > 0) {
            "$baseUrl/PersonRequests/Edit/$requestId"
        } else {
            val params = mutableListOf<String>()
            if (preselectedDate != null) {
                params.add("calendarView=Month")
                params.add("returnValue=$preselectedDate")
            }
            if (preselectedTypeId != null && preselectedTypeId > 0) {
                params.add("requestTypeId=$preselectedTypeId")
            }
            if (params.isEmpty()) "$baseUrl/PersonRequests/Edit"
            else "$baseUrl/PersonRequests/Edit?${params.joinToString("&")}"
        }

        val html = BackgroundAuthHelper.fetchAuthenticatedPages(context, listOf(targetUrl))?.firstOrNull()
            ?: return@withContext null
        val parsed = parseRequestFormHtml(html, targetUrl)
        if (parsed != null && (requestId == null || requestId <= 0)) {
            saveFormTemplate(
                context = context,
                baseUrl = baseUrl,
                state = parsed,
                isDefaultType = (preselectedTypeId == null || preselectedTypeId <= 0)
            )
        }
        parsed
    }

    suspend fun submitRequestForm(
        context: Context,
        formState: RequestFormState,
        selectedTypeId: Int,
        isFullDay: Boolean,
        dateFromText: String,
        timeFromText: String,
        dateToText: String,
        timeToText: String,
        infoText: String,
        isDelete: Boolean = false
    ): RequestSubmitResult = withContext(Dispatchers.IO) {
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) {
            return@withContext RequestSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_59bcb5b4))
        }
        BackgroundAuthHelper.ensureDesiredSessionCulture(context)

        fun ensureSeconds(hhmm: String, fallback: String): String {
            val clean = hhmm.trim().ifEmpty { fallback }
            val parts = clean.split(":")
            return when {
                parts.size >= 3 -> clean
                parts.size == 2 -> "${parts[0].padStart(2, '0')}:${parts[1].padStart(2, '0')}:00"
                else -> "$fallback:00"
            }
        }

        val effectiveDateTo = if (formState.isOneDayOnly) dateFromText else dateToText
        val fullDayBoolStr = if (isFullDay) "true" else "false"
        val fullDayCapStr = if (isFullDay) "True" else "False"

        val effectiveHidden = LinkedHashMap(formState.hiddenFields)
        if (formState.rowId == 0) {
            val freshMemToken = synchronized(formCacheLock) {
                if (cachedFormBaseUrl == baseUrl) cachedVerificationToken else ""
            }
            if (freshMemToken.isNotBlank()) {
                effectiveHidden["__RequestVerificationToken"] = freshMemToken
            }
        }
        if (effectiveHidden["__RequestVerificationToken"].isNullOrBlank()) {
            val freshForm = fetchRequestFormState(
                context = context,
                requestId = formState.rowId.takeIf { it > 0 },
                preselectedTypeId = if (formState.rowId == 0) selectedTypeId else null
            )
            if (freshForm != null) {
                for ((k, v) in freshForm.hiddenFields) {
                    if (k == "__RequestVerificationToken" || !effectiveHidden.containsKey(k)) {
                        effectiveHidden[k] = v
                    }
                }
            }
        }

        val params = mutableListOf<Pair<String, String>>()
        for ((k, v) in effectiveHidden) {
            if (k == "FullDayStatusInView") {
                params.add(k to fullDayCapStr)
            } else if (k == "SeriesDateFrom" || k == "SeriesDateTo") {
                continue
            } else {
                params.add(k to v)
            }
        }

        params.add("PersonRequestTypeId" to selectedTypeId.toString())
        params.add("VacationYearId" to "0")
        params.add("SeriesRequest" to "false")
        val useUsDateFormat = formState.dateFromText.contains("/") ||
            effectiveHidden["SeriesDateFrom"]?.contains("/") == true ||
            SessionCookieStore.isEnglishCulture(context, baseUrl)
        fun formatDateForServer(rawDate: String): String {
            if (!useUsDateFormat) return rawDate
            val parsed = ShiftDomainUtils.parseFlexibleServerDate(rawDate) ?: return rawDate
            return parsed.format(US_DATE_FMT)
        }
        val serverDateFrom = formatDateForServer(dateFromText)
        val serverDateTo = formatDateForServer(effectiveDateTo)

        params.add("SeriesDateFrom" to (effectiveHidden["SeriesDateFrom"] ?: if (useUsDateFormat) "01/01/0001" else "01.01.0001"))
        params.add("SeriesDateTo" to (effectiveHidden["SeriesDateTo"] ?: if (useUsDateFormat) "01/02/0001" else "02.01.0001"))
        params.add("Monday" to "false")
        params.add("Tuesday" to "false")
        params.add("Wednesday" to "false")
        params.add("Thursday" to "false")
        params.add("Friday" to "false")
        params.add("Saturday" to "false")
        params.add("Sunday" to "false")
        params.add("SeriesWeekRecurrence" to "0")
        params.add("FullDay" to fullDayBoolStr)
        params.add("DateFrom" to serverDateFrom)
        params.add("TimeFrom" to if (isFullDay) "00:00:00" else ensureSeconds(timeFromText, "08:00"))
        params.add("DateTo" to serverDateTo)
        params.add("TimeTo" to if (isFullDay) "00:00:00" else ensureSeconds(timeToText, "16:00"))
        params.add("Info" to infoText)
        if (isDelete) {
            params.add("action:Remove" to "Poista")
        } else {
            params.add("action:Edit" to "Tallenna")
        }

        val postUrl = NumeronApiClient.resolveAbsoluteUrl(baseUrl, formState.actionUrl)
        val encoded = NumeronApiClient.formEncode(params)

        var resp = NumeronApiClient.executeAjaxPost(
            context = context,
            baseUrl = baseUrl,
            urlString = postUrl,
            body = encoded,
            accept = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
            refererPath = formState.actionUrl
        )
        val isExpiredResp = NumeronApiClient.isSessionExpiredResponse(resp)
        val isTokenErrorResp = resp != null && (resp.statusCode == 400 || resp.statusCode == 500)
        if (isExpiredResp || isTokenErrorResp) {
            if (isExpiredResp) {
                val reauthed = BackgroundAuthHelper.ensureAuthenticatedSession(context, forceRefresh = true)
                if (!reauthed) {
                    return@withContext RequestSubmitResult.Failed(DemoModeHelper.str(context, R.string.req_err_session_expired))
                }
            }
            val refreshedForm = fetchRequestFormState(
                context = context,
                requestId = formState.rowId.takeIf { it > 0 },
                preselectedTypeId = if (formState.rowId == 0) selectedTypeId else null
            )
            val freshToken = refreshedForm?.hiddenFields?.get("__RequestVerificationToken")
            if (freshToken.isNullOrBlank()) {
                if (isExpiredResp) {
                    return@withContext RequestSubmitResult.Failed(DemoModeHelper.str(context, R.string.req_err_session_expired))
                }
            } else {
                var replacedToken = false
                val retriedParams = params.mapTo(ArrayList(params.size + 1)) { (k, v) ->
                    if (k == "__RequestVerificationToken") {
                        replacedToken = true
                        k to freshToken
                    } else {
                        k to v
                    }
                }
                if (!replacedToken) {
                    retriedParams.add("__RequestVerificationToken" to freshToken)
                }
                resp = NumeronApiClient.executeAjaxPost(
                    context = context,
                    baseUrl = baseUrl,
                    urlString = postUrl,
                    body = NumeronApiClient.formEncode(retriedParams),
                    accept = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
                    refererPath = formState.actionUrl
                )
            }
        }

        if (resp == null) {
            return@withContext RequestSubmitResult.Failed(DemoModeHelper.str(context, R.string.req_err_network))
        }

        if (NumeronApiClient.isSessionExpiredResponse(resp)) {
            return@withContext RequestSubmitResult.Failed(DemoModeHelper.str(context, R.string.req_err_session_expired))
        }

        if (resp.statusCode in 300..399 && !resp.location.contains("/Login", ignoreCase = true)) {
            return@withContext RequestSubmitResult.Success()
        }

        if (resp.statusCode in 200..299) {
            val doc = Jsoup.parse(resp.body)
            if (doc.selectFirst("#PersonRequestTypeId") == null) {
                return@withContext RequestSubmitResult.Success()
            }
            val errSelectors = listOf(
                ".alert-danger",
                "#ValidatorForStartEndMessageDiv",
                "#OrgLockMessageDiv",
                "#PublishedPeriodsMessageDiv",
                "#PaymentLockMessageDiv",
                "#ValidatorForPersonRequestTypeDiv",
                ".validation-summary-errors",
                ".field-validation-error"
            )
            val errors = mutableListOf<String>()
            for (sel in errSelectors) {
                doc.select(sel).forEach { el ->
                    el.select("button.close").remove()
                    val t = NumeronApiClient.normalizeSpaces(el.text())
                    if (t.isNotEmpty() && t != "Pakollinen kenttä)" && t !in errors) {
                        errors.add(t)
                    }
                }
            }
            val errMsg = errors.joinToString("\n")
                .ifEmpty { DemoModeHelper.str(context, R.string.req_err_save_check) }
            return@withContext RequestSubmitResult.Rejected(errMsg)
        }

        RequestSubmitResult.Failed(DemoModeHelper.str(context, R.string.req_err_server_code, resp.statusCode))
    }

    suspend fun fetchRequests(context: Context, filter: String = "active"): RequestsFetchResult =
        withContext(Dispatchers.IO) {
            val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
            if (baseUrl.isBlank()) {
                return@withContext RequestsFetchResult(
                    null,
                    errorMessage = DemoModeHelper.str(context, R.string.ui_ca90a6fa)
                )
            }
            if (BackgroundAuthHelper.isCredentialBlocked(context)) {
                return@withContext RequestsFetchResult(
                    null,
                    errorMessage = DemoModeHelper.str(context, R.string.ui_aadf2606)
                )
            }

            if (!NumeronApiClient.isSessionLikelyValid(context, baseUrl, isAutoStamping = false)) {
                BackgroundAuthHelper.ensureAuthenticatedSession(context)
            } else {
                BackgroundAuthHelper.ensureDesiredSessionCulture(context)
            }

            var json = executeRequestsPost(context, baseUrl, filter)
            if (json == null) {
                val reauthed = BackgroundAuthHelper.ensureAuthenticatedSession(context, forceRefresh = true)
                if (reauthed) {
                    json = executeRequestsPost(context, baseUrl, filter)
                }
            }

            if (json == null) {
                val cached = NumeronCacheStore.loadCachedRequests(context, filter)
                return@withContext if (cached != null) {
                    RequestsFetchResult(
                        cached,
                        fromCache = true,
                        errorMessage = DemoModeHelper.str(context, R.string.ui_9c9c660f)
                    )
                } else {
                    RequestsFetchResult(
                        null,
                        errorMessage = DemoModeHelper.str(context, R.string.ui_92dc3c11)
                    )
                }
            }

            val parsed = parseRequestsJson(context, json)
            if (parsed != null) {
                NumeronCacheStore.saveCachedRequestsJson(context, filter, json, parsed)
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putLong("last_valid_session_ms", System.currentTimeMillis())
                    .apply()
                RequestsFetchResult(parsed, fromCache = false)
            } else {
                RequestsFetchResult(
                    null,
                    errorMessage = DemoModeHelper.str(context, R.string.ui_b8fb5624)
                )
            }
        }

    private fun executeRequestsPost(context: Context, baseUrl: String, filter: String): String? {
        val safeFilter = ShiftDomainUtils.normalizeRequestFilter(filter)
        val resp = NumeronApiClient.executeAjaxPost(
            context = context,
            baseUrl = baseUrl,
            urlString = "$baseUrl/PersonRequests/Read",
            body = "sort=&page=1&pageSize=100&group=&filter=&selectedFilter=$safeFilter",
            accept = "application/json, text/javascript, */*; q=0.01",
            refererPath = "/PersonRequests/List"
        ) ?: return null
        if (resp.statusCode != 200) return null
        return if (resp.body.trim().startsWith("{")) resp.body else null
    }

    fun parseRequestsJson(context: Context, jsonStr: String): List<PersonRequestItem>? {
        return try {
            val root = JSONObject(jsonStr)
            val dataArray = root.optJSONArray("data") ?: root.optJSONArray("Data") ?: return emptyList()
            val list = ArrayList<PersonRequestItem>(dataArray.length())

            for (i in 0 until dataArray.length()) {
                val item = dataArray.optJSONObject(i) ?: continue
                val id = item.optInt("Id", -1).let { if (it > 0) it else item.optInt("RowId", -1) }
                if (id <= 0) continue

                val rawStatus = NumeronApiClient.optCleanString(item, "Status").toIntOrNull()
                    ?: NumeronApiClient.optCleanString(item, "StatusId").toIntOrNull()
                    ?: item.optInt("Status", -1).let { if (it > 0) it else item.optInt("StatusId", -1) }
                val rawDesc = NumeronApiClient.optCleanString(item, "StatusDescription")
                val statusCode = resolveStatusCode(rawStatus, rawDesc)
                val statusDesc = rawDesc.ifEmpty { fallbackStatusLabel(context, statusCode) }

                val type = NumeronApiClient.optCleanString(item, "Type", DemoModeHelper.str(context, R.string.ui_2b9745b6))
                val dateFrom = parseLocalDate(NumeronApiClient.optCleanString(item, "DateFrom"))
                val dateTo = parseLocalDate(NumeronApiClient.optCleanString(item, "DateTo"))
                val timeFromText = parseTimeSpan(item.optJSONObject("TimeFromTimeSpan"))
                val timeToText = parseTimeSpan(item.optJSONObject("TimeToTimeSpan"))
                val info = NumeronApiClient.optCleanString(item, "Info")
                val belongsToSeries = item.optBoolean("BelongsToSeries", false)
                val approvedBy = NumeronApiClient.optCleanString(item, "ApprovedBy")
                val approvedDateMs = parseDotNetDateMs(NumeronApiClient.optCleanString(item, "ApprovedDate"))

                list.add(
                    PersonRequestItem(
                        id = id,
                        type = type,
                        dateFrom = dateFrom,
                        dateTo = dateTo,
                        timeFromText = timeFromText,
                        timeToText = timeToText,
                        info = info,
                        statusCode = statusCode,
                        statusDescription = statusDesc,
                        belongsToSeries = belongsToSeries,
                        approvedBy = approvedBy,
                        approvedDateMs = approvedDateMs
                    )
                )
            }
            list
        } catch (_: Exception) {
            null
        }
    }

    private fun resolveStatusCode(rawStatus: Int, statusDesc: String): Int {
        if (rawStatus == 10 || rawStatus == 40 || rawStatus == 50 || rawStatus == 80) return rawStatus
        val lower = statusDesc.trim().lowercase()
        if (lower.isEmpty()) return rawStatus
        return when {
            lower.contains("odottaa") || lower.contains("pending") || lower.contains("waiting") || lower.contains("väntar") -> 10
            lower.contains("osittain") || lower.contains("partial") || lower.contains("delvis") -> 40
            lower.contains("hylätty") || lower.contains("reject") || lower.contains("denied") || lower.contains("avslag") -> 80
            lower.contains("hyväksytty") || lower.contains("approved") || lower.contains("godkänd") -> 50
            else -> rawStatus
        }
    }

    private fun fallbackStatusLabel(context: Context, statusId: Int): String = when (statusId) {
        10 -> DemoModeHelper.str(context, R.string.req_status_pending)
        40 -> DemoModeHelper.str(context, R.string.req_status_partial)
        50 -> DemoModeHelper.str(context, R.string.req_status_approved)
        80 -> DemoModeHelper.str(context, R.string.req_status_rejected)
        else -> ""
    }

    private fun parseDotNetDateMs(raw: String): Long? {
        val match = DOTNET_DATE_REGEX.find(raw.trim()) ?: return null
        return match.groupValues[1].toLongOrNull()
    }

    private fun parseLocalDate(raw: String): LocalDate? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.equals("null", ignoreCase = true)) return null
        val ms = parseDotNetDateMs(trimmed)
        if (ms != null) {
            return Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()
        }
        val iso = ISO_DATE_PREFIX_REGEX.find(trimmed)?.groupValues?.get(1)
        if (iso != null) {
            return try {
                LocalDate.parse(iso)
            } catch (_: Exception) {
                null
            }
        }
        return null
    }

    private fun parseTimeSpan(obj: JSONObject?): String {
        if (obj == null) return ""
        val hours = obj.optInt("Hours", 0)
        val minutes = obj.optInt("Minutes", 0)
        if (hours == 0 && minutes == 0) return ""
        return String.format(Locale.US, "%02d:%02d", hours, minutes)
    }
}
