#!/usr/bin/env python3
# Numeron Vuorovahti - Tiedotteiden linkitys kalenterin jaksolle & määräpäivän värikoodaus (patch.py)
#
# 1. NativeShiftsView.kt:
#    - Lisää jumpToDate(targetDate: LocalDate) -metodin, joka avaa kyseisen päivämäärän kuukauden.
# 2. MainActivity.kt & NativeStampView.kt:
#    - Lisää onOpenCalendarDate-paluukutsun, jolla tiedotteesta voi siirtyä suoraan Vuorot-välilehdelle
#      oikean työvuorolistajakson kohdalle.
# 3. NativeBulletinsSheet.kt:
#    - Tunnistaa tiedotteesta työvuorotoiveiden määräpäivän ja jakson (ShiftDomainUtils.parseRequestDeadlineFromBulletin).
#    - Värikoodaa tiedotteen yläreunan korostuksen, "TIEDOTE"-otsikon ja uuden määräpäiväpillerin
#      samalla logiikalla kuin kalenterin jaksorivillä: <= 3 pv jäljellä -> varoitusväri (warningColors/warningIconHex),
#      muuten korostusväri (infoColors/accentHex).
#    - Lisää "Avaa jakso kalenterissa" / "Open period in calendar" -painikkeen, joka hyppää suoraan
#      kalenteriin kyseisen jakson (periodStart) kuukauteen.
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import sys
from pathlib import Path


def find_repo_root() -> Path | None:
    for c in [Path("."), Path("numeron-vuorovahti-2-with-light-theme")]:
        if (c / "app/src/main/java/fi/numeron/vuorovahti").is_dir():
            return c
    for p in Path(".").rglob("MainActivity.kt"):
        if ".git" not in p.parts and "build" not in p.parts:
            for parent in p.parents:
                if (parent / "app/src/main/AndroidManifest.xml").exists():
                    return parent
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


def ensure_import(text: str, imp: str) -> str:
    if f"import {imp}" in text:
        return text
    lines = text.splitlines()
    last_imp_idx = -1
    for idx, line in enumerate(lines):
        if line.startswith("import "):
            last_imp_idx = idx
    if last_imp_idx >= 0:
        lines = lines[: last_imp_idx + 1] + [f"import {imp}"] + lines[last_imp_idx + 1 :]
        return "\n".join(lines) + ("\n" if text.endswith("\n") else "")
    return text


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "fun jumpToDate(targetDate: LocalDate)" not in text:
        anchor = """    fun jumpToCurrentMonth() {
        val nowYm = YearMonth.now()
        val prevMonth = displayedMonth
        if (prevMonth != nowYm) {
            displayedMonth = nowYm
            animateMonthSlide(if (nowYm.isAfter(prevMonth)) 1 else -1)
        }
        applyThemeColors(reRenderGrid = false)
        loadMonth(forceNetwork = false, fromSwipe = false)
    }"""
        addition = anchor + """

    fun jumpToDate(targetDate: LocalDate) {
        val targetYm = YearMonth.from(targetDate)
        val prevMonth = displayedMonth
        if (prevMonth != targetYm) {
            displayedMonth = targetYm
            animateMonthSlide(if (targetYm.isAfter(prevMonth)) 1 else -1)
        }
        applyThemeColors(reRenderGrid = false)
        loadMonth(forceNetwork = false, fromSwipe = false)
    }"""
        if anchor in text:
            text = text.replace(anchor, addition, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsView.kt")
        return True
    print("  [OK - jo sovellettu] NativeShiftsView.kt")
    return False


def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_init = """        val v = NativeStampView(
            context = this,
            scope = scope,
            onOpenSettings = { btnNavSettings.performClick() }
        )"""
    new_init = """        val v = NativeStampView(
            context = this,
            scope = scope,
            onOpenSettings = { btnNavSettings.performClick() },
            onOpenCalendarDate = { targetDate ->
                navigateToTab(Tab.SHIFTS, triggerOnShow = false)
                ensureNativeShiftsView().jumpToDate(targetDate)
            }
        )"""
    if "onOpenCalendarDate =" not in text and old_init in text:
        text = text.replace(old_init, new_init, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt")
        return True
    print("  [OK - jo sovellettu] MainActivity.kt")
    return False


def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_ctor = """class NativeStampView(
    context: Context,
    internal val scope: CoroutineScope,
    private val onOpenSettings: () -> Unit
) : LinearLayout(context) {"""
    new_ctor = """class NativeStampView(
    context: Context,
    internal val scope: CoroutineScope,
    private val onOpenSettings: () -> Unit,
    private val onOpenCalendarDate: ((LocalDate) -> Unit)? = null
) : LinearLayout(context) {"""
    if "private val onOpenCalendarDate:" not in text and old_ctor in text:
        text = text.replace(old_ctor, new_ctor, 1)

    old_all = """                NativeBulletinsSheet.showAllBulletinsSheet(context, currentBulletins) {
                    renderBulletinsCard()
                }"""
    new_all = """                NativeBulletinsSheet.showAllBulletinsSheet(
                    context = context,
                    items = currentBulletins,
                    onSeenChanged = { renderBulletinsCard() },
                    onOpenCalendarDate = onOpenCalendarDate
                )"""
    if "onOpenCalendarDate = onOpenCalendarDate" not in text and old_all in text:
        text = text.replace(old_all, new_all, 1)

    old_detail = """                NativeBulletinsSheet.showBulletinDetailSheet(
                    context = context,
                    item = latest,
                    onSeenChanged = { renderBulletinsCard() }
                )"""
    new_detail = """                NativeBulletinsSheet.showBulletinDetailSheet(
                    context = context,
                    item = latest,
                    onSeenChanged = { renderBulletinsCard() },
                    onOpenCalendarDate = onOpenCalendarDate
                )"""
    if old_detail in text:
        text = text.replace(old_detail, new_detail, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt")
        return True
    print("  [OK - jo sovellettu] NativeStampView.kt")
    return False


def patch_bulletins_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import(text, "java.time.LocalDate")
    text = ensure_import(text, "java.time.temporal.ChronoUnit")

    # 1. showBulletinDetailSheet signature
    old_sig = """    fun showBulletinDetailSheet(
        context: Context,
        item: BulletinItem,
        onDismissReturn: (() -> Unit)? = null,
        onSeenChanged: (() -> Unit)? = null
    ) {"""
    new_sig = """    fun showBulletinDetailSheet(
        context: Context,
        item: BulletinItem,
        onDismissReturn: (() -> Unit)? = null,
        onSeenChanged: (() -> Unit)? = null,
        onOpenCalendarDate: ((LocalDate) -> Unit)? = null
    ) {"""
    if old_sig in text:
        text = text.replace(old_sig, new_sig, 1)

    # 2. Deadline parsing & color coding for header + accent
    old_colors = """        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)"""
    new_colors = """        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val parsedDeadline = ShiftDomainUtils.parseRequestDeadlineFromBulletin(item)
        val today = LocalDate.now()
        val activeDeadline = parsedDeadline?.takeIf { !today.isAfter(it.deadlineDate) }
        val deadlineDaysLeft = activeDeadline?.let { ChronoUnit.DAYS.between(today, it.deadlineDate) }
        val isUrgentDeadline = deadlineDaysLeft != null && deadlineDaysLeft <= 3L
        val sheetAccentHex = if (isUrgentDeadline) UiStyleHelper.warningIconHex(context) else accentHex
        val sheetAccentColor = UiStyleHelper.parseColorCached(sheetAccentHex)"""
    if "val parsedDeadline = ShiftDomainUtils.parseRequestDeadlineFromBulletin(item)" not in text and old_colors in text:
        text = text.replace(old_colors, new_colors, 1)

    old_top_color = """                text = DemoModeHelper.str(context, R.string.ui_7853113a)
                setTextColor(accentColor)"""
    new_top_color = """                text = DemoModeHelper.str(context, R.string.ui_7853113a)
                setTextColor(sheetAccentColor)"""
    if old_top_color in text:
        text = text.replace(old_top_color, new_top_color, 1)

    # 3. Deadline badge pill below title
    old_after_title = """        val bodySpanned = formatBulletinSpanned(context, item.htmlBody)"""
    new_after_title = """        if (activeDeadline != null && deadlineDaysLeft != null) {
            val dlDateStr = activeDeadline.deadlineDate.format(ShiftDomainUtils.FMT_DATE_SINGLE)
            val dlText = if (deadlineDaysLeft == 0L) {
                DemoModeHelper.str(context, R.string.req_deadline_today, dlDateStr)
            } else {
                DemoModeHelper.str(context, R.string.req_deadline_days_left, dlDateStr, deadlineDaysLeft)
            }
            val (dlBgHex, dlBdHex, dlFgHex) = if (isUrgentDeadline) {
                UiStyleHelper.warningColors(context)
            } else {
                UiStyleHelper.infoColors(context)
            }
            val dlPill = TextView(context).apply {
                text = dlText
                setTextColor(UiStyleHelper.parseColorCached(dlFgHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.hairlineBg(context, dlBgHex, 10f, dlBdHex)
                setPadding(dp(12), dp(7), dp(12), dp(7))
                UiStyleHelper.applyTabularNums(this)
            }
            root.addView(
                dlPill,
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(12)
                }
            )
        }

        val bodySpanned = formatBulletinSpanned(context, item.htmlBody)"""
    if "if (activeDeadline != null && deadlineDaysLeft != null)" not in text and old_after_title in text:
        text = text.replace(old_after_title, new_after_title, 1)

    # 4. Use sheetAccentHex on dialog & add navigatingToCalendar guard + calendar jump button
    old_dialog = """        val dialog = UiStyleHelper.createBottomSheetDialog(context, root, accentHex = accentHex)
        val returnOnDismiss = (onDismissReturn != null)
        dialog.setOnDismissListener {
            if (returnOnDismiss) {
                onDismissReturn?.invoke()
            }
        }

        val actionRow = LinearLayout(context).apply {"""

    new_dialog = """        val dialog = UiStyleHelper.createBottomSheetDialog(context, root, accentHex = sheetAccentHex)
        var navigatingToCalendar = false
        val returnOnDismiss = (onDismissReturn != null)
        dialog.setOnDismissListener {
            if (returnOnDismiss && !navigatingToCalendar) {
                onDismissReturn?.invoke()
            }
        }

        if (parsedDeadline != null && onOpenCalendarDate != null) {
            val en = DemoModeHelper.isEnglish(context)
            val btnOpenCal = Button(context).apply {
                text = if (en) "Open period in calendar" else "Avaa jakso kalenterissa"
                isAllCaps = false
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    navigatingToCalendar = true
                    dialog.dismiss()
                    onOpenCalendarDate.invoke(parsedDeadline.periodStart)
                }
            }
            root.addView(
                btnOpenCal,
                LayoutParams(LayoutParams.MATCH_PARENT, dp(44)).apply {
                    bottomMargin = dp(10)
                }
            )
        }

        val actionRow = LinearLayout(context).apply {"""

    if "var navigatingToCalendar = false" not in text and old_dialog in text:
        text = text.replace(old_dialog, new_dialog, 1)

    # 5. showAllBulletinsSheet signature & forwarding
    old_all_sig = """    fun showAllBulletinsSheet(
        context: Context,
        items: List<BulletinItem>,
        onSeenChanged: (() -> Unit)? = null
    ) {"""
    new_all_sig = """    fun showAllBulletinsSheet(
        context: Context,
        items: List<BulletinItem>,
        onSeenChanged: (() -> Unit)? = null,
        onOpenCalendarDate: ((LocalDate) -> Unit)? = null
    ) {"""
    if old_all_sig in text:
        text = text.replace(old_all_sig, new_all_sig, 1)

    old_all_call = """                        showBulletinDetailSheet(
                            context = context,
                            item = item,
                            onDismissReturn = { showAllBulletinsSheet(context, items, onSeenChanged) },
                            onSeenChanged = onSeenChanged
                        )"""
    new_all_call = """                        showBulletinDetailSheet(
                            context = context,
                            item = item,
                            onDismissReturn = { showAllBulletinsSheet(context, items, onSeenChanged, onOpenCalendarDate) },
                            onSeenChanged = onSeenChanged,
                            onOpenCalendarDate = onOpenCalendarDate
                        )"""
    if old_all_call in text:
        text = text.replace(old_all_call, new_all_call, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeBulletinsSheet.kt")
        return True
    print("  [OK - jo sovellettu] NativeBulletinsSheet.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0
    for fname, fn in [
        ("NativeShiftsView.kt", patch_native_shifts_view),
        ("MainActivity.kt", patch_main_activity),
        ("NativeStampView.kt", patch_native_stamp_view),
        ("NativeBulletinsSheet.kt", patch_bulletins_sheet),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
