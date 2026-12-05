#!/usr/bin/env python3
# Numeron Vuorovahti - Idempotentti päivitys uuden toiveen oletuspäivään ja päivävalitsimen alarajaan (patch.py)
# - ShiftDomainUtils.kt:
#   * Lisää resolveFirstAllowedNewRequestDate(context): hakee ensimmäisen tulevan päivän,
#     jolle uusia työvuorotoiveita voi esittää (noudattaa tiedotteen aktiivista takarajaa ja varasääntöä)
# - NativeRequestsView.kt:
#   * Uutta toivetta avattaessa laskee alarajapäivän taustasäikeessä (Dispatchers.IO), välittää sen
#     oletuspäiväksi lomakehakuun (/PersonRequests/Edit) ja rajaa alkupäivän vähintään siihen
#   * Asettaa DatePickerDialog.datePicker.minDate -alarajan sekä Alkaa- että Päättyy-valitsimille,
#     jolloin taaksepäin selaus ja aiempien päivien valinta ennen sallittua alarajaa estyy
# - Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa sen.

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


# 1. ShiftDomainUtils.kt
def patch_shift_domain_utils(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_anchor = """    fun isNewRequestBlockedForPeriod(context: Context, targetDate: LocalDate): Boolean =
        getNewRequestBlockReason(context, targetDate, en = false) != null"""

    new_block = """    fun isNewRequestBlockedForPeriod(context: Context, targetDate: LocalDate): Boolean =
        getNewRequestBlockReason(context, targetDate, en = false) != null

    fun resolveFirstAllowedNewRequestDate(context: Context): LocalDate {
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

    if "fun resolveFirstAllowedNewRequestDate(" not in text and old_anchor in text:
        text = text.replace(old_anchor, new_block, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftDomainUtils.kt: lisätty resolveFirstAllowedNewRequestDate()")
        return True
    print("  [OK - jo sovellettu] ShiftDomainUtils.kt")
    return False


# 2. NativeRequestsView.kt
def patch_native_requests_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 2a. populateForm-signatuuri + oletuspäivän rajaus minAllowedDate-alarajaan
    old_pop_a = """        fun populateForm(initialState: RequestFormState) {
            if (!dialog.isShowing) return
            loadingBox.visibility = View.GONE
            formBox.removeAllViews()
            formBox.visibility = View.VISIBLE

            var activeState = initialState
            var selectedTypeId = activeState.selectedTypeId
            var isFullDay = activeState.isFullDay
            var dateFrom = try {
                LocalDate.parse(activeState.dateFromText, DateTimeFormatter.ofPattern("dd.MM.yyyy"))
            } catch (_: Exception) {
                preselectedDate ?: LocalDate.now()
            }
            var dateTo = try {
                LocalDate.parse(activeState.dateToText, DateTimeFormatter.ofPattern("dd.MM.yyyy"))
            } catch (_: Exception) {
                dateFrom
            }"""

    old_pop_b = """        fun populateForm(initialState: RequestFormState) {
            if (!dialog.isShowing) return
            loadingBox.visibility = View.GONE
            formBox.removeAllViews()
            formBox.visibility = View.VISIBLE

            var activeState = initialState
            var selectedTypeId = activeState.selectedTypeId
            var isFullDay = activeState.isFullDay
            var dateFrom = try {
                LocalDate.parse(activeState.dateFromText, FMT_DATE)
            } catch (_: Exception) {
                preselectedDate ?: LocalDate.now()
            }
            var dateTo = try {
                LocalDate.parse(activeState.dateToText, FMT_DATE)
            } catch (_: Exception) {
                dateFrom
            }"""

    new_pop = """        fun populateForm(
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
            }"""

    if "minAllowedDate: LocalDate? = null" not in text:
        if old_pop_a in text:
            text = text.replace(old_pop_a, new_pop, 1)
        elif old_pop_b in text:
            text = text.replace(old_pop_b, new_pop, 1)

    # 2b. Toivetyypin vaihto säilyttää minAllowedDate-alarajan ja valitun päivän
    old_reload_call = """                                    if (reloaded != null) {
                                        populateForm(reloaded)
                                    } else {"""
    new_reload_call = """                                    if (reloaded != null) {
                                        populateForm(reloaded, minAllowedDate, dateFrom)
                                    } else {"""
    if "populateForm(reloaded, minAllowedDate, dateFrom)" not in text and old_reload_call in text:
        text = text.replace(old_reload_call, new_reload_call, 1)

    # 2c. DatePickerDialog minDate sekä Päättyy- että Alkaa-valitsimille
    old_pickers = """                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    DatePickerDialog(
                        context,
                        { _, y, m, d ->
                            val picked = LocalDate.of(y, m + 1, d)
                            dateTo = if (picked.isBefore(dateFrom)) dateFrom else picked
                            text = dateTo.format(fmtDmy)
                        },
                        dateTo.year,
                        dateTo.monthValue - 1,
                        dateTo.dayOfMonth
                    ).show()
                }
            }
            dateToBox.addView(btnDateTo, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            btnDateFrom.setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                DatePickerDialog(
                    context,
                    { _, y, m, d ->
                        dateFrom = LocalDate.of(y, m + 1, d)
                        btnDateFrom.text = dateFrom.format(fmtDmy)
                        if (activeState.isOneDayOnly || dateTo.isBefore(dateFrom)) {
                            dateTo = dateFrom
                            btnDateTo.text = dateTo.format(fmtDmy)
                        }
                    },
                    dateFrom.year,
                    dateFrom.monthValue - 1,
                    dateFrom.dayOfMonth
                ).show()
            }"""

    new_pickers = """                setOnClickListener {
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
            }"""

    if "picker.datePicker.minDate =" not in text and old_pickers in text:
        text = text.replace(old_pickers, new_pickers, 1)

    # 2d. Alkulataus: laske ensimmäinen sallittu päivä IO-säikeessä ja välitä lomakehakuun
    old_initial_load = """        scope.launch {
            val loaded = NumeronApiClient.fetchRequestFormState(
                context = context,
                requestId = requestId,
                preselectedDate = preselectedDate,
                preselectedTypeId = preselectedTypeId
            )
            if (!dialog.isShowing) return@launch
            if (loaded != null) {
                populateForm(loaded)
            } else {"""

    new_initial_load = """        scope.launch {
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
            } else {"""

    if "ShiftDomainUtils.resolveFirstAllowedNewRequestDate(context)" not in text and old_initial_load in text:
        text = text.replace(old_initial_load, new_initial_load, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeRequestsView.kt: uuden toiveen oletuspäivä ja päivävalitsimen minDate-alaraja")
        return True
    print("  [OK - jo sovellettu] NativeRequestsView.kt")
    return False


def main() -> int:
    pkg = find_pkg_dir()
    if pkg is None:
        print("[VIRHE] Paketinhakemistoa fi/numeron/vuorovahti ei löytynyt.")
        return 1

    changed = 0
    tasks = [
        ("ShiftDomainUtils.kt", patch_shift_domain_utils),
        ("NativeRequestsView.kt", patch_native_requests_view),
    ]

    for fname, fn in tasks:
        p = pkg / fname
        if p.exists():
            print(f"Käsitellään: {p}")
            if fn(p):
                changed += 1
        else:
            print(f"  [VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
