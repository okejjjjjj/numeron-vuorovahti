#!/usr/bin/env python3
# Numeron Vuorovahti - Uuden toiveen lomakkeen välitön avaus, tyyppivälimuisti & esilataus (patch.py)
#
# 1. NumeronRequestsApi.kt:
#    - Muisti- ja levyvälimuisti (vv_request_form_templates.json) uuden toiveen lomakepohjille
#      sekä tyyppikohtaisille kenttäsäännöille (requestTypeId)
#    - CSRF-token (__RequestVerificationToken) pidetään vain muistissa (ei koskaan levylle),
#      päivitetään hiljaisesti taustalla ja uusitaan tarvittaessa automaattisesti lähetyksessä
#    - Lisää preloadFormTemplatesFromDisk(), getMemoryCachedNewRequestFormTemplate(),
#      getCachedNewRequestFormTemplate(), needsFormTokenRefresh(), prefetchNewRequestFormTemplate()
#      ja clearFormTemplateCache()
# 2. NativeRequestsFormSheet.kt:
#    - Uusi toive aukeaa heti muisti-/levyvälimuistista ilman latauspyörää, ja token päivitetään
#      tarvittaessa hiljaisesti taustalla nollaamatta käyttäjän syötteitä
#    - Toivetyypin vaihto avaa välimuistissa olevan tyypin välittömästi ja säilyttää jo kirjoitetun lisätiedon
# 3. NativeRequestsView.kt & MainActivity.kt:
#    - Esilataa lomakepohjat levyltä muistiin käynnistyksessä ja esihakee tuoreen pohjan taustalla
#      käynnistyksen yhteydessä sekä Toiveet-välilehdelle siirryttäessä
# 4. BackgroundAuthHelper.kt & DemoModeHelper.kt:
#    - Tyhjentää lomakevälimuistin istunnon nollauksessa ja demotilasta poistuttaessa
# 5. ShiftDomainUtils.kt:
#    - Optimoi resolveFirstAllowedNewRequestDate() lukemaan ankkurimaanantain ja tiedote-deadlinet
#      vain kerran ennen päiväsilmukkaa
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
import sys
from pathlib import Path


def find_pkg_dir() -> Path | None:
    for c in [
        Path("app/src/main/java/fi/numeron/vuorovahti"),
        Path("src/main/java/fi/numeron/vuorovahti"),
    ]:
        if c.exists() and c.is_dir():
            return c
    for p in Path(".").rglob("MainActivity.kt"):
        if ".git" not in p.parts and "build" not in p.parts:
            return p.parent
    return None


def read_text_keep_nl(path: Path) -> tuple[str, str]:
    raw = path.read_bytes().decode("utf-8")
    nl = "\r\n" if "\r\n" in raw else "\n"
    return raw.replace("\r\n", "\n"), nl


def write_text_keep_nl(path: Path, content: str, nl: str) -> None:
    out = content.replace("\r\n", "\n")
    if nl == "\r\n":
        out = out.replace("\n", "\r\n")
    path.write_bytes(out.encode("utf-8"))


def ensure_import_exact(text: str, import_line: str) -> str:
    if re.search(r"^" + re.escape(import_line) + r"\s*$", text, flags=re.MULTILINE):
        return text
    matches = list(re.finditer(r"^import [^\n]+$", text, flags=re.MULTILINE))
    if matches:
        last = matches[-1]
        return text[: last.end()] + "\n" + import_line + text[last.end() :]
    return import_line + "\n" + text


# 1. NumeronRequestsApi.kt
def patch_numeron_requests_api(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import org.json.JSONArray")
    text = ensure_import_exact(text, "import java.io.File")

    old_header = """    private const val PREFS_NAME = "NumeronPrefs"

    private val DOTNET_DATE_REGEX = Regex("/Date\\\\((-?\\\\d+)\\\\)/")
    private val ISO_DATE_PREFIX_REGEX = Regex("^(\\\\d{4}-\\\\d{2}-\\\\d{2})")"""

    new_header = """    private const val PREFS_NAME = "NumeronPrefs"
    private const val FORM_TEMPLATE_CACHE_FILE = "vv_request_form_templates.json"
    private const val FORM_TOKEN_TTL_MS = 5L * 60_000L
    private const val PREFETCH_COOLDOWN_MS = 10L * 60_000L

    private val DOTNET_DATE_REGEX = Regex("/Date\\\\((-?\\\\d+)\\\\)/")
    private val ISO_DATE_PREFIX_REGEX = Regex("^(\\\\d{4}-\\\\d{2}-\\\\d{2})")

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
    }"""

    if "FORM_TEMPLATE_CACHE_FILE" not in text and old_header in text:
        text = text.replace(old_header, new_header, 1)

    old_fetch_end = """        val html = BackgroundAuthHelper.fetchAuthenticatedPages(context, listOf(targetUrl))?.firstOrNull()
            ?: return@withContext null
        parseRequestFormHtml(html, targetUrl)
    }"""

    new_fetch_end = """        val html = BackgroundAuthHelper.fetchAuthenticatedPages(context, listOf(targetUrl))?.firstOrNull()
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
    }"""

    if "saveFormTemplate(" not in text.split("suspend fun fetchRequestFormState(")[-1].split("suspend fun submitRequestForm(")[0] and old_fetch_end in text:
        text = text.replace(old_fetch_end, new_fetch_end, 1)

    old_submit_params = """        val params = mutableListOf<Pair<String, String>>()
        for ((k, v) in formState.hiddenFields) {
            if (k == "FullDayStatusInView") {
                params.add(k to fullDayCapStr)
            } else {
                params.add(k to v)
            }
        }"""

    new_submit_params = """        val effectiveHidden = LinkedHashMap(formState.hiddenFields)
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
            } else {
                params.add(k to v)
            }
        }"""

    if "val effectiveHidden = LinkedHashMap(formState.hiddenFields)" not in text and old_submit_params in text:
        text = text.replace(old_submit_params, new_submit_params, 1)

    old_retry = """        if (NumeronApiClient.isSessionExpiredResponse(resp)) {
            val reauthed = BackgroundAuthHelper.ensureAuthenticatedSession(context, forceRefresh = true)
            if (!reauthed) {
                return@withContext RequestSubmitResult.Failed(if (en) "Session expired" else "Istunto vanhentunut")
            }
            val refreshedForm = fetchRequestFormState(
                context = context,
                requestId = formState.rowId.takeIf { it > 0 }
            )
            val freshToken = refreshedForm?.hiddenFields?.get("__RequestVerificationToken")
            if (freshToken.isNullOrBlank()) {
                return@withContext RequestSubmitResult.Failed(if (en) "Session expired" else "Istunto vanhentunut")
            }
            val retriedParams = params.map { (k, v) ->
                if (k == "__RequestVerificationToken") k to freshToken else k to v
            }
            resp = NumeronApiClient.executeAjaxPost(
                context = context,
                baseUrl = baseUrl,
                urlString = postUrl,
                body = NumeronApiClient.formEncode(retriedParams),
                accept = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
                refererPath = formState.actionUrl
            )
        }"""

    new_retry = """        val isExpiredResp = NumeronApiClient.isSessionExpiredResponse(resp)
        val isTokenErrorResp = resp != null && (resp.statusCode == 400 || resp.statusCode == 500)
        if (isExpiredResp || isTokenErrorResp) {
            if (isExpiredResp) {
                val reauthed = BackgroundAuthHelper.ensureAuthenticatedSession(context, forceRefresh = true)
                if (!reauthed) {
                    return@withContext RequestSubmitResult.Failed(if (en) "Session expired" else "Istunto vanhentunut")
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
                    return@withContext RequestSubmitResult.Failed(if (en) "Session expired" else "Istunto vanhentunut")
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
        }"""

    if "val isTokenErrorResp =" not in text and old_retry in text:
        text = text.replace(old_retry, new_retry, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronRequestsApi.kt: lomakepohjien muisti-/levyvälimuisti, esilataus & token-uusinta")
        return True
    print("  [OK - jo sovellettu] NumeronRequestsApi.kt")
    return False


# 2. NativeRequestsFormSheet.kt
def patch_native_requests_form_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_show = """    val dialog = UiStyleHelper.createBottomSheetDialog(context, root, accentHex = accentHex)
    var activeFormJob: Job? = null
    dialog.setOnDismissListener {
        activeFormJob?.cancel()
        activeFormJob = null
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
    dialog.show()"""

    new_show = """    val dialog = UiStyleHelper.createBottomSheetDialog(context, root, accentHex = accentHex)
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
    root.addView(btnClose, LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(6) })"""

    if "var silentRefreshJob: Job? = null" not in text and old_show in text:
        text = text.replace(old_show, new_show, 1)

    old_pop_head = """        var activeState = initialState
        var selectedTypeId = activeState.selectedTypeId
        var isFullDay = activeState.isFullDay"""

    new_pop_head = """        var activeState = initialState
        var selectedTypeId = activeState.selectedTypeId
        var isFullDay = activeState.isFullDay
        var editInfoRef: EditText? = null"""

    if "var editInfoRef: EditText? = null" not in text and old_pop_head in text:
        text = text.replace(old_pop_head, new_pop_head, 1)

    # Bind editInfoRef right after editInfo creation
    old_edit_info_end = """        UiStyleHelper.attachCharCounter(editInfo, txtCounter, 255)"""
    new_edit_info_end = """        editInfoRef = editInfo
        UiStyleHelper.attachCharCounter(editInfo, txtCounter, 255)"""
    if "editInfoRef = editInfo" not in text and old_edit_info_end in text:
        text = text.replace(old_edit_info_end, new_edit_info_end, 1)

    # Instant type switch from cache + preserve typed info text
    old_type_switch = """                        if (opt.id != selectedTypeId) {
                            formBox.visibility = View.GONE
                            loadingBox.visibility = View.VISIBLE
                            activeFormJob?.cancel()
                            activeFormJob = scope.launch {
                                val reloaded = NumeronRequestsApi.fetchRequestFormState(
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
                        }"""

    new_type_switch = """                        if (opt.id != selectedTypeId) {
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
                        }"""

    if "val cachedTypeState = NumeronRequestsApi.getMemoryCachedNewRequestFormTemplate(" not in text and old_type_switch in text:
        text = text.replace(old_type_switch, new_type_switch, 1)

    # Instant initial open from memory/disk cache + silent background token refresh
    old_tail_load = """    activeFormJob = scope.launch {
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
        val loaded = NumeronRequestsApi.fetchRequestFormState(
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
                    text = DemoModeHelper.str(context, R.string.ui_42c00669)
                    setTextColor(Color.parseColor(errFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setTypeface(null, Typeface.BOLD)
                    background = UiStyleHelper.hairlineBg(context, errBg, 12f, errBd)
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                }
            )
        }
    }"""

    new_tail_load = """    fun launchSilentTokenRefreshIfNeeded(targetDate: LocalDate?, typeId: Int?) {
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

    val instantMinDate = if (!isEdit) ShiftDomainUtils.resolveFirstAllowedNewRequestDate(context) else null
    val instantDate = when {
        isEdit -> preselectedDate
        preselectedDate != null && instantMinDate != null && preselectedDate.isBefore(instantMinDate) -> instantMinDate
        preselectedDate != null -> preselectedDate
        else -> instantMinDate
    }
    val memCachedNewForm = if (!isEdit) {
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
            if (!isEdit) {
                val diskCached = withContext(Dispatchers.IO) {
                    NumeronRequestsApi.getCachedNewRequestFormTemplate(
                        context = context,
                        preselectedDate = instantDate,
                        preselectedTypeId = preselectedTypeId
                    )
                }
                if (!dialog.isShowing) return@launch
                if (diskCached != null) {
                    populateForm(diskCached, instantMinDate, instantDate)
                    launchSilentTokenRefreshIfNeeded(instantDate, diskCached.selectedTypeId)
                    return@launch
                }
            }
            val loaded = NumeronRequestsApi.fetchRequestFormState(
                context = context,
                requestId = requestId,
                preselectedDate = instantDate,
                preselectedTypeId = preselectedTypeId
            )
            if (!dialog.isShowing) return@launch
            if (loaded != null) {
                populateForm(loaded, instantMinDate, instantDate)
            } else {
                loadingBox.visibility = View.GONE
                formBox.visibility = View.VISIBLE
                val (errBg, errBd, errFg) = UiStyleHelper.negativeColors(context)
                formBox.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.ui_42c00669)
                        setTextColor(Color.parseColor(errFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        setTypeface(null, Typeface.BOLD)
                        background = UiStyleHelper.hairlineBg(context, errBg, 12f, errBd)
                        setPadding(dp(14), dp(12), dp(14), dp(12))
                    }
                )
            }
        }
    }"""

    if "fun launchSilentTokenRefreshIfNeeded(" not in text and old_tail_load in text:
        text = text.replace(old_tail_load, new_tail_load, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeRequestsFormSheet.kt: välitön avaus & tyyppivaihto välimuistista")
        return True
    print("  [OK - jo sovellettu] NativeRequestsFormSheet.kt")
    return False


# 3. NativeRequestsView.kt (taustaesilataus välilehden avauksessa)
def patch_native_requests_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_on_show = """    fun onShow(forceNetwork: Boolean = false) {
        applyThemeColors(reRenderList = false)
        updateLocalizedLabels()
        loadRequests(forceNetwork = forceNetwork, fromSwipe = false)
    }"""

    new_on_show = """    fun onShow(forceNetwork: Boolean = false) {
        applyThemeColors(reRenderList = false)
        updateLocalizedLabels()
        loadRequests(forceNetwork = forceNetwork, fromSwipe = false)
        val appCtx = context.applicationContext
        AppCoroutines.launchIo {
            NumeronRequestsApi.prefetchNewRequestFormTemplate(appCtx)
        }
    }"""

    if "NumeronRequestsApi.prefetchNewRequestFormTemplate(" not in text and old_on_show in text:
        text = text.replace(old_on_show, new_on_show, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeRequestsView.kt: esilataa uuden toiveen lomakepohjan taustalla")
        return True
    print("  [OK - jo sovellettu] NativeRequestsView.kt")
    return False


# 4. MainActivity.kt (levyesilataus + taustaprefetch käynnistyksessä)
def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_preload = """            CalendarChangeTracker.preload(this@MainActivity)
            NumeronCacheStore.loadCachedBulletins(this@MainActivity)"""
    new_preload = """            CalendarChangeTracker.preload(this@MainActivity)
            NumeronCacheStore.loadCachedBulletins(this@MainActivity)
            NumeronRequestsApi.preloadFormTemplatesFromDisk(this@MainActivity)"""
    if "NumeronRequestsApi.preloadFormTemplatesFromDisk(" not in text and old_preload in text:
        text = text.replace(old_preload, new_preload, 1)

    old_bg = """                if (!DemoModeHelper.isDemoEnabled(this@MainActivity)) {
                    SupportBillingHelper.consumeUnfinishedPurchasesInBackground(this@MainActivity)
                }"""
    new_bg = """                if (!DemoModeHelper.isDemoEnabled(this@MainActivity)) {
                    SupportBillingHelper.consumeUnfinishedPurchasesInBackground(this@MainActivity)
                    NumeronRequestsApi.prefetchNewRequestFormTemplate(this@MainActivity)
                }"""
    if "NumeronRequestsApi.prefetchNewRequestFormTemplate(" not in text and old_bg in text:
        text = text.replace(old_bg, new_bg, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt: lomakepohjan levyesilataus & taustaprefetch")
        return True
    print("  [OK - jo sovellettu] MainActivity.kt")
    return False


# 5. BackgroundAuthHelper.kt & DemoModeHelper.kt (välimuistin tyhjennys)
def patch_cache_invalidation(pkg: Path) -> int:
    changed = 0

    bah = pkg / "BackgroundAuthHelper.kt"
    text, nl = read_text_keep_nl(bah)
    orig = text
    old_clear = "            NumeronCacheStore.clearMemoryCaches()"
    new_clear = (
        "            NumeronCacheStore.clearMemoryCaches()\n"
        "            NumeronRequestsApi.clearFormTemplateCache(context)"
    )
    if "NumeronRequestsApi.clearFormTemplateCache(" not in text and old_clear in text:
        text = text.replace(old_clear, new_clear, 1)
    if text != orig:
        write_text_keep_nl(bah, text, nl)
        print("  [PÄIVITETTY] BackgroundAuthHelper.kt: tyhjentää lomakevälimuistin clearSessionCache():ssa")
        changed += 1
    else:
        print("  [OK - jo sovellettu] BackgroundAuthHelper.kt")

    dm = pkg / "DemoModeHelper.kt"
    text, nl = read_text_keep_nl(dm)
    orig = text
    old_dm = "                NumeronCacheStore.clearMemoryCaches()"
    new_dm = (
        "                NumeronCacheStore.clearMemoryCaches()\n"
        "                NumeronRequestsApi.clearFormTemplateCache(appCtx)"
    )
    if "NumeronRequestsApi.clearFormTemplateCache(" not in text and old_dm in text:
        text = text.replace(old_dm, new_dm, 1)
    if text != orig:
        write_text_keep_nl(dm, text, nl)
        print("  [PÄIVITETTY] DemoModeHelper.kt: tyhjentää lomakevälimuistin demotilasta poistuttaessa")
        changed += 1
    else:
        print("  [OK - jo sovellettu] DemoModeHelper.kt")

    return changed


# 6. ShiftDomainUtils.kt (optimoi resolveFirstAllowedNewRequestDate)
def patch_shift_domain_utils(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_fn = """    fun resolveFirstAllowedNewRequestDate(context: Context): LocalDate {
        val today = LocalDate.now()
        val anchorMonday = resolvePeriodAnchorMonday(context)
        val currentRange = resolvePeriodRange(today, anchorMonday)
        var candidate = currentRange.end.plusDays(1L)
        if (!candidate.isAfter(today)) {
            candidate = today.plusDays(1L)
        }
        for (i in 0 until 366) {
            if (!isNewRequestBlockedForPeriod(context, candidate)) {
                return candidate
            }
            candidate = candidate.plusDays(1L)
        }
        return currentRange.start.plusDays(3L * PERIOD_DAYS)
    }"""

    new_fn = """    fun resolveFirstAllowedNewRequestDate(context: Context): LocalDate {
        val today = LocalDate.now()
        val anchorMonday = resolvePeriodAnchorMonday(context)
        val currentRange = resolvePeriodRange(today, anchorMonday)
        val currentIdx = currentRange.index
        val deadlines = if (DemoModeHelper.isDemoEnabled(context)) {
            parseRequestDeadlinesFromBulletins(DemoModeHelper.generateDemoBulletins(context))
        } else {
            NumeronCacheStore.getCurrentBulletinDeadlines(context)
        }
        var candidate = currentRange.end.plusDays(1L)
        if (!candidate.isAfter(today)) {
            candidate = today.plusDays(1L)
        }
        for (i in 0 until 366) {
            val targetIdx = resolvePeriodRange(candidate, anchorMonday).index
            if (targetIdx > currentIdx) {
                val dl = deadlines.firstOrNull { d ->
                    !candidate.isBefore(d.periodStart) && !candidate.isAfter(d.periodEnd)
                }
                val blocked = if (dl != null) {
                    today.isAfter(dl.deadlineDate)
                } else {
                    targetIdx == currentIdx + 1L || targetIdx == currentIdx + 2L
                }
                if (!blocked) {
                    return candidate
                }
            }
            candidate = candidate.plusDays(1L)
        }
        return currentRange.start.plusDays(3L * PERIOD_DAYS)
    }"""

    if "val deadlines = if (DemoModeHelper.isDemoEnabled(context))" not in text.split("fun resolveFirstAllowedNewRequestDate(")[-1] and old_fn in text:
        text = text.replace(old_fn, new_fn, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftDomainUtils.kt: optimoitu resolveFirstAllowedNewRequestDate() (1 prefs/deadline-haku)")
        return True
    print("  [OK - jo sovellettu] ShiftDomainUtils.kt")
    return False


def main() -> int:
    pkg = find_pkg_dir()
    if pkg is None:
        print("[VIRHE] Paketinhakemistoa fi/numeron/vuorovahti ei löytynyt.")
        return 1

    changed = 0
    for fname, fn in [
        ("NumeronRequestsApi.kt", patch_numeron_requests_api),
        ("NativeRequestsFormSheet.kt", patch_native_requests_form_sheet),
        ("NativeRequestsView.kt", patch_native_requests_view),
        ("MainActivity.kt", patch_main_activity),
        ("ShiftDomainUtils.kt", patch_shift_domain_utils),
    ]:
        p = pkg / fname
        if p.exists():
            print(f"Käsitellään: {p}")
            if fn(p):
                changed += 1
        else:
            print(f"  [VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1

    changed += patch_cache_invalidation(pkg)

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
