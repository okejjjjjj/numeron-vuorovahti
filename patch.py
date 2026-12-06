#!/usr/bin/env python3
# Numeron Vuorovahti - Kaikkien 14 Kotlin-kääntäjävaroituksen (warnings) poisto (patch.py)
#
# Korjaa kaikki :app:compileReleaseKotlin -vaiheen varoitukset (0 varoitusta tavoitteena):
# 1. DemoModeHelper.kt:
#    - Locale("fi") -> Locale.forLanguageTag("fi") (deprecated Java constructor)
# 2. NativeShiftsView.kt, NativeShiftsDialogs.kt & NativeShiftsGridRenderer.kt:
#    - Poistaa käyttämättömän periodEnd-parametrin resolvePeriodNumbering()-metodista ja sen kutsuista
# 3. SettingsDialogHelper.kt:
#    - Poistaa 7 käyttämätöntä paikallista väri-/teemamuuttujaa
#      (themeBgHex, themeTextSoft, themeTextHint, themePosText, themeNegText, softTextColor, hintTextColor)
#    - Korjaa varjostetun hostAct-muuttujan finishSave()-funktiossa (hostAct -> exitAct)
#    - Korjaa päällekkäisen return@withContext-tunnisteen checkSyncDisableAndFinish()-funktiossa
#      antamalla sisemmälle lohkolle oman tunnisteen checkMain@
# 4. SettingsSystemHelper.kt, SettingsAboutTabBuilder.kt & SettingsDialogHelper.kt:
#    - Poistaa käyttämättömän en-parametrin openPrivacyPolicy()- ja SettingsAboutTabBuilder.build()-metodeista
# 5. ShiftSummaryCardsHelper.kt & NativeShiftsDialogs.kt:
#    - Poistaa käyttämättömän en-parametrin buildAllowanceCardView()- ja buildRequestsSummaryCardView()-metodeista
#
# Idempotentti: toimii riippumatta siitä, onko aiempi 5 tiedoston varoitussiivous jo ajettu.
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


REPLACEMENTS: list[tuple[str, list[tuple[str, str]]]] = [
    (
        "DemoModeHelper.kt",
        [
            (
                'cfg.setLocale(if (en) Locale.ENGLISH else Locale("fi"))',
                'cfg.setLocale(if (en) Locale.ENGLISH else Locale.forLanguageTag("fi"))',
            ),
        ],
    ),
    (
        "NativeShiftsView.kt",
        [
            (
                "internal fun resolvePeriodNumbering(periodStart: LocalDate, periodEnd: LocalDate, anchorMonday: LocalDate): PeriodNumbering {",
                "internal fun resolvePeriodNumbering(periodStart: LocalDate, anchorMonday: LocalDate): PeriodNumbering {",
            ),
        ],
    ),
    (
        "NativeShiftsGridRenderer.kt",
        [
            (
                "val pNum = resolvePeriodNumbering(periodStart, periodEnd, anchorMonday)",
                "val pNum = resolvePeriodNumbering(periodStart, anchorMonday)",
            ),
        ],
    ),
    (
        "NativeShiftsDialogs.kt",
        [
            (
                "val pNum = resolvePeriodNumbering(periodStart, periodEnd, ShiftDomainUtils.resolvePeriodAnchorMonday(context))",
                "val pNum = resolvePeriodNumbering(periodStart, ShiftDomainUtils.resolvePeriodAnchorMonday(context))",
            ),
            (
                "val allowBox = ShiftSummaryCardsHelper.buildAllowanceCardView(context, periodAllow, en)",
                "val allowBox = ShiftSummaryCardsHelper.buildAllowanceCardView(context, periodAllow)",
            ),
            (
                """        combinedMap = combinedMap,
        en = en,
        onRequestClick = {""",
                """        combinedMap = combinedMap,
        onRequestClick = {""",
            ),
        ],
    ),
    (
        "ShiftSummaryCardsHelper.kt",
        [
            (
                """    fun buildAllowanceCardView(
        context: Context,
        summary: ShiftAllowanceSummary,
        en: Boolean
    ): LinearLayout {""",
                """    fun buildAllowanceCardView(
        context: Context,
        summary: ShiftAllowanceSummary
    ): LinearLayout {""",
            ),
            (
                """    fun buildRequestsSummaryCardView(
        context: Context,
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        combinedMap: Map<LocalDate, CalendarDisplayDay>,
        en: Boolean,
        onRequestClick: ((LocalDate, LocalDate?) -> Unit)? = null
    ): LinearLayout? {""",
                """    fun buildRequestsSummaryCardView(
        context: Context,
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        combinedMap: Map<LocalDate, CalendarDisplayDay>,
        onRequestClick: ((LocalDate, LocalDate?) -> Unit)? = null
    ): LinearLayout? {""",
            ),
            (
                "buildAllowanceCardView(context, summary, en),",
                "buildAllowanceCardView(context, summary),",
            ),
            (
                "val monthReqBox = buildRequestsSummaryCardView(context, rangeStart, rangeEnd, combinedMap, en, boundClick)",
                "val monthReqBox = buildRequestsSummaryCardView(context, rangeStart, rangeEnd, combinedMap, boundClick)",
            ),
        ],
    ),
    (
        "SettingsSystemHelper.kt",
        [
            (
                "    fun openPrivacyPolicy(context: Context, en: Boolean) {",
                "    fun openPrivacyPolicy(context: Context) {",
            ),
        ],
    ),
    (
        "SettingsAboutTabBuilder.kt",
        [
            (
                """    fun build(
        context: Context,
        secAbout: LinearLayout,
        ui: SettingsUiKit,
        en: Boolean
    ): SettingsAboutTabResult {""",
                """    fun build(
        context: Context,
        secAbout: LinearLayout,
        ui: SettingsUiKit
    ): SettingsAboutTabResult {""",
            ),
            (
                "setOnClickListener { SettingsSystemHelper.openPrivacyPolicy(context, en) }",
                "setOnClickListener { SettingsSystemHelper.openPrivacyPolicy(context) }",
            ),
        ],
    ),
    (
        "SettingsDialogHelper.kt",
        [
            ("        val themeBgHex = ui.themeBgHex\n", ""),
            ("        val themeTextSoft = ui.themeTextSoft\n", ""),
            ("        val themeTextHint = ui.themeTextHint\n", ""),
            ("        val themePosText = ui.themePosText\n", ""),
            ("        val themeNegText = ui.themeNegText\n", ""),
            ("        val softTextColor = ui.softTextColor\n", ""),
            ("        val hintTextColor = ui.hintTextColor\n", ""),
            (
                "setOnClickListener { SettingsSystemHelper.openPrivacyPolicy(context, en) }",
                "setOnClickListener { SettingsSystemHelper.openPrivacyPolicy(context) }",
            ),
            (
                "val aboutTab = SettingsAboutTabBuilder.build(context, secAbout, ui, en)",
                "val aboutTab = SettingsAboutTabBuilder.build(context, secAbout, ui)",
            ),
            (
                """                    DemoModeHelper.clearDemoDataOnExit(appCtx) {
                        val hostAct = context as? Activity
                        val uiAlive = hostAct == null || (!hostAct.isFinishing && !hostAct.isDestroyed)""",
                """                    DemoModeHelper.clearDemoDataOnExit(appCtx) {
                        val exitAct = context as? Activity
                        val uiAlive = exitAct == null || (!exitAct.isFinishing && !exitAct.isDestroyed)""",
            ),
            (
                """                        withContext(Dispatchers.Main) {
                            val act = context as? Activity
                            if (isDialogDismissed || (act != null && (act.isFinishing || act.isDestroyed))) return@withContext""",
                """                        withContext(Dispatchers.Main) checkMain@{
                            val act = context as? Activity
                            if (isDialogDismissed || (act != null && (act.isFinishing || act.isDestroyed))) return@checkMain""",
            ),
        ],
    ),
]


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    for fname, pairs in REPLACEMENTS:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        text, nl = read_text_keep_nl(p)
        orig = text
        for old_s, new_s in pairs:
            if old_s in text:
                text = text.replace(old_s, new_s, 1)
        if text != orig:
            write_text_keep_nl(p, text, nl)
            print(f"  [PÄIVITETTY] {fname}")
            changed += 1
        else:
            print(f"  [OK - jo sovellettu] {fname}")

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
