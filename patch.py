#!/usr/bin/env python3
# Numeron Vuorovahti - Vaihe 1: Kääntäjävaroitusten poisto & inline-allokaatioiden optimointi (patch.py)
#
# 1. NativeRequestsFormSheet.kt:
#    - Korjaa päällekkäisen lambda-tunnisteen (setOnClickListener rowClick@{ ... return@rowClick }).
#    - Korvaa inline DateTimeFormatter.ofPattern("MM/dd/yyyy") -> ShiftDomainUtils.FMT_DATE_US
#      ja poistaa käyttämättömäksi jäävän DateTimeFormatter-importin.
# 2. NumeronRequestsApi.kt:
#    - Korvaa DateTimeFormatter.ofPattern("MM/dd/yyyy") -> ShiftDomainUtils.FMT_DATE_US.
# 3. ShiftDomainUtils.kt:
#    - Lisää FMT_DATE_US-vakion (MM/dd/yyyy).
#    - Poistaa käyttämättömän `prefs`-muuttujan isOtherLocation()-funktiosta.
# 4. NativeRequestsView.kt, NativeStampFormSheet.kt & NativeStampShiftLogic.kt:
#    - Poistaa käyttämättömät muuttujat (`primaryColor`, `borderColor`, `isDemo`).
# 5. NativeStampView.kt:
#    - Siirtää renderState()-funktion inline Regex("\\s*[–—-]\\s*") companion object -vakioon
#      SHIFT_TIME_SPLIT_REGEX.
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


def apply_replacements(path: Path, replacements: list[tuple[str, str]]) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    for old, new in replacements:
        if old in text:
            text = text.replace(old, new, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.name}")
        return True
    print(f"  [OK - jo sovellettu] {path.name}")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    targets: list[tuple[str, list[tuple[str, str]]]] = [
        (
            "ShiftDomainUtils.kt",
            [
                (
                    '    val FMT_DAY_MONTH_PADDED: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.")\n',
                    '    val FMT_DAY_MONTH_PADDED: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.")\n'
                    '    val FMT_DATE_US: DateTimeFormatter = DateTimeFormatter.ofPattern("MM/dd/yyyy")\n',
                ),
                (
                    """    fun isOtherLocation(context: Context, vararg candidatesRaw: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!DemoModeHelper.isHighlightOtherLocationEnabled(context)) return false""",
                    """    fun isOtherLocation(context: Context, vararg candidatesRaw: String): Boolean {
        if (!DemoModeHelper.isHighlightOtherLocationEnabled(context)) return false""",
                ),
            ],
        ),
        (
            "NativeRequestsFormSheet.kt",
            [
                (
                    """                    setPadding(dp(14), dp(11), dp(14), dp(11))
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        typeDialog.dismiss()
                        if (opt.id != selectedTypeId) {
                            if (isDemo) {
                                selectedTypeId = opt.id
                                btnType.text = ShiftRequestsHelper.translateRequestTypeLabel(context, opt.label)
                                return@setOnClickListener
                            }""",
                    """                    setPadding(dp(14), dp(11), dp(14), dp(11))
                    setOnClickListener rowClick@{
                        UiStyleHelper.performTickHaptic(it)
                        typeDialog.dismiss()
                        if (opt.id != selectedTypeId) {
                            if (isDemo) {
                                selectedTypeId = opt.id
                                btnType.text = ShiftRequestsHelper.translateRequestTypeLabel(context, opt.label)
                                return@rowClick
                            }""",
                ),
                (
                    '                                    DateTimeFormatter.ofPattern("MM/dd/yyyy")',
                    '                                    ShiftDomainUtils.FMT_DATE_US',
                ),
                (
                    "import java.time.format.DateTimeFormatter\n",
                    "",
                ),
            ],
        ),
        (
            "NumeronRequestsApi.kt",
            [
                (
                    '    private val US_DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("MM/dd/yyyy")',
                    '    private val US_DATE_FMT: DateTimeFormatter = ShiftDomainUtils.FMT_DATE_US',
                ),
            ],
        ),
        (
            "NativeRequestsView.kt",
            [
                (
                    """        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))""",
                    """        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))""",
                ),
            ],
        ),
        (
            "NativeStampFormSheet.kt",
            [
                (
                    """    val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
    val borderColor = UiStyleHelper.parseColorCached(UiStyleHelper.borderHex(context))
    val strongColor = UiStyleHelper.parseColorCached(UiStyleHelper.textStrongHex(context))""",
                    """    val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
    val strongColor = UiStyleHelper.parseColorCached(UiStyleHelper.textStrongHex(context))""",
                ),
            ],
        ),
        (
            "NativeStampShiftLogic.kt",
            [
                (
                    """internal fun NativeStampView.renderStampsTable(rows: List<StampHistoryRow>) {
    stampsListContainer.removeAllViews()
    val isDemo = DemoModeHelper.isDemoEnabled(context)
    val mutedHex = UiStyleHelper.textMutedHex(context)""",
                    """internal fun NativeStampView.renderStampsTable(rows: List<StampHistoryRow>) {
    stampsListContainer.removeAllViews()
    val mutedHex = UiStyleHelper.textMutedHex(context)""",
                ),
            ],
        ),
        (
            "NativeStampView.kt",
            [
                (
                    '        internal val SHIFT_BOUNDS_REGEX = Regex("(\\\\d{1,2}):(\\\\d{2})\\\\s*[-–—]\\\\s*(\\\\d{1,2}):(\\\\d{2})")\n',
                    '        internal val SHIFT_BOUNDS_REGEX = Regex("(\\\\d{1,2}):(\\\\d{2})\\\\s*[-–—]\\\\s*(\\\\d{1,2}):(\\\\d{2})")\n'
                    '        private val SHIFT_TIME_SPLIT_REGEX = Regex("\\\\s*[–—-]\\\\s*")\n',
                ),
                (
                    '            val timeParts = state.shiftTimes.split(Regex("\\\\s*[–—-]\\\\s*"), limit = 2)',
                    '            val timeParts = state.shiftTimes.split(SHIFT_TIME_SPLIT_REGEX, limit = 2)',
                ),
            ],
        ),
    ]

    for fname, reps in targets:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        # Guard idempotency for additions
        if fname == "ShiftDomainUtils.kt":
            txt = p.read_text(encoding="utf-8")
            if "val FMT_DATE_US:" in txt:
                reps = reps[1:]
        elif fname == "NativeStampView.kt":
            txt = p.read_text(encoding="utf-8")
            if "private val SHIFT_TIME_SPLIT_REGEX" in txt:
                reps = reps[1:]
        if apply_replacements(p, reps):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
