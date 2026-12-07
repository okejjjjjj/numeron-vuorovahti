#!/usr/bin/env python3
# Numeron Vuorovahti - Palvelintekstien käännösten poisto, jakson lukituksen etusivukäännös
# ja järjestelmän päivä-/aikavalitsimien kielituki (patch.py)
#
# 1. ShiftDomainUtils.kt, NativeStampShiftLogic.kt, NativeStampFormSheet.kt & NativeStampView.kt:
#    - Poistaa palvelimen tekstien käännösfunktiot localizeStampDayText() ja localizeReasonCodeLabel()
#      (palvelimen palauttamat päivä- ja syykooditekstit näytetään sellaisinaan)
#    - Säilyttää monikielisen parsinnan (parseStampRowDateTime) palvelimen kielestä riippumattomana
# 2. ShiftDomainUtils.kt, values/strings.xml & values-fi/strings.xml:
#    - Laajentaa tiedotteiden seuraavan jakson lukituksen/toiveajan tunnistusta (lukit*/lock*)
#      ja lisää etusivukortin varapolun (req_deadline_compact_no_label) myös tiedotteille ilman
#      jaksonumeroa (X/YYYY); korttia avattaessa näytetään alkuperäinen teksti sellaisenaan
# 3. DemoModeHelper.kt & MainActivity.kt:
#    - Lisää DemoModeHelper.wrapLocalizedContext()-apumetodin ja MainActivity.attachBaseContext()-
#      ylikirjoituksen, jolloin Androidin DatePickerDialog ja TimePickerDialog noudattavat sovelluksen
#      kielivalintaa
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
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


def ensure_import_exact(text: str, import_line: str) -> str:
    if re.search(r"^" + re.escape(import_line) + r"\s*$", text, flags=re.MULTILINE):
        return text
    matches = list(re.finditer(r"^import [^\n]+$", text, flags=re.MULTILINE))
    if matches:
        last = matches[-1]
        return text[: last.end()] + "\n" + import_line + text[last.end() :]
    return import_line + "\n" + text


# 1. ShiftDomainUtils.kt
def patch_shift_domain_utils(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_dl_regex = '    private val BULLETIN_DEADLINE_AFTER_REGEX = Regex("(?:viimeistään|päättyy|sulkeutuu|by|deadline|until)\\\\s+(?:[a-zäöå]+\\\\s+)?(\\\\d{1,2})\\\\.(\\\\d{1,2})\\\\.(?:(\\\\d{4}))?", RegexOption.IGNORE_CASE)'
    new_dl_regex = '    private val BULLETIN_DEADLINE_AFTER_REGEX = Regex("(?:viimeistään|päättyy|sulkeutuu|lukitt\\\\w*|lukitaan|by|deadline|until|locks?|locked)\\\\s+(?:[a-zäöå]+\\\\s+)?(\\\\d{1,2})\\\\.(\\\\d{1,2})\\\\.(?:(\\\\d{4}))?", RegexOption.IGNORE_CASE)'
    if old_dl_regex in text:
        text = text.replace(old_dl_regex, new_dl_regex, 1)

    old_localize_fns = """    fun localizeStampDayText(context: Context, rawDayText: String): String {
        val trimmed = rawDayText.trim()
        return when (trimmed.lowercase()) {
            "tänään", "today", "idag" -> DemoModeHelper.str(context, R.string.ui_0f2d125f)
            "eilen", "yesterday", "igår" -> DemoModeHelper.str(context, R.string.ui_bf3bc037)
            "huomenna", "tomorrow", "imorgon" -> DemoModeHelper.str(context, R.string.ui_5e794dcb)
            else -> trimmed
        }
    }

    fun localizeReasonCodeLabel(context: Context, rawLabel: String): String {
        val trimmed = rawLabel.trim()
        return when (trimmed.lowercase()) {
            "normaali työaika", "normal working time", "normal arbetstid" ->
                DemoModeHelper.str(context, R.string.ui_079a731b)
            else -> trimmed
        }
    }

"""
    if old_localize_fns in text:
        text = text.replace(old_localize_fns, "", 1)

    old_kw = '        if (!lower.contains("toive") && !lower.contains("request")) return null'
    new_kw = '        if (!lower.contains("toive") && !lower.contains("request") && !lower.contains("lukit") && !lower.contains("lock")) return null'
    if old_kw in text:
        text = text.replace(old_kw, new_kw)

    old_compact = """        val dl = parseRequestDeadlineFromBulletin(item)
        if (dl != null && dl.periodLabel.isNotBlank()) {
            val ddmm = dl.deadlineDate.format(FMT_DAY_MONTH_PADDED)
            return DemoModeHelper.str(context, R.string.req_deadline_compact, dl.periodLabel, ddmm)
        }"""
    new_compact = """        val dl = parseRequestDeadlineFromBulletin(item)
        if (dl != null) {
            val ddmm = dl.deadlineDate.format(FMT_DAY_MONTH_PADDED)
            return if (dl.periodLabel.isNotBlank()) {
                DemoModeHelper.str(context, R.string.req_deadline_compact, dl.periodLabel, ddmm)
            } else {
                DemoModeHelper.str(context, R.string.req_deadline_compact_no_label, ddmm)
            }
        }"""
    if old_compact in text:
        text = text.replace(old_compact, new_compact, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftDomainUtils.kt: poistettu palvelintekstien käännökset & laajennettu lukitustiedotteen tunnistusta")
        return True
    print("  [OK - jo sovellettu] ShiftDomainUtils.kt")
    return False


# 2. DemoModeHelper.kt
def patch_demo_mode_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import android.os.LocaleList")

    old_anchor = "    fun isEnglish(context: Context): Boolean {"
    new_helper = """    fun wrapLocalizedContext(base: Context): Context {
        val lang = getAppLanguage(base)
        if (lang == LANG_SYSTEM) return base
        val locale = if (lang == LANG_EN) Locale.ENGLISH else Locale.forLanguageTag("fi")
        val cfg = Configuration(base.resources.configuration)
        cfg.setLocale(locale)
        cfg.setLocales(LocaleList(locale))
        return base.createConfigurationContext(cfg)
    }

    fun isEnglish(context: Context): Boolean {"""

    if "fun wrapLocalizedContext(" not in text and old_anchor in text:
        text = text.replace(old_anchor, new_helper, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] DemoModeHelper.kt: lisätty wrapLocalizedContext()")
        return True
    print("  [OK - jo sovellettu] DemoModeHelper.kt")
    return False


# 3. MainActivity.kt
def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_oncreate = "    override fun onCreate(savedInstanceState: Bundle?) {"
    new_oncreate = """    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(DemoModeHelper.wrapLocalizedContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {"""

    if "override fun attachBaseContext(" not in text and old_oncreate in text:
        text = text.replace(old_oncreate, new_oncreate, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt: attachBaseContext() päivä-/aikavalitsimien kielelle")
        return True
    print("  [OK - jo sovellettu] MainActivity.kt")
    return False


# 4. Call sites + strings.xml
SIMPLE_REPLACEMENTS: list[tuple[str, list[tuple[str, str]]]] = [
    (
        "app/src/main/java/fi/numeron/vuorovahti/NativeStampShiftLogic.kt",
        [
            (
                "text = ShiftDomainUtils.localizeStampDayText(context, row.dayText)",
                "text = row.dayText.trim()",
            ),
        ],
    ),
    (
        "app/src/main/java/fi/numeron/vuorovahti/NativeStampFormSheet.kt",
        [
            (
                "text = ShiftDomainUtils.localizeReasonCodeLabel(context, code.label)",
                "text = code.label.trim()",
            ),
            (
                "btnRc.text = ShiftDomainUtils.localizeReasonCodeLabel(context, cur.label)",
                "btnRc.text = cur.label.trim()",
            ),
        ],
    ),
    (
        "app/src/main/java/fi/numeron/vuorovahti/NativeStampView.kt",
        [
            (
                "val rcLabel = activeRc?.label?.let { ShiftDomainUtils.localizeReasonCodeLabel(context, it) } ?: DemoModeHelper.str(context, R.string.ui_079a731b)",
                "val rcLabel = activeRc?.label?.trim()?.takeIf { it.isNotEmpty() } ?: DemoModeHelper.str(context, R.string.ui_079a731b)",
            ),
        ],
    ),
    (
        "app/src/main/res/values/strings.xml",
        [
            (
                '    <string name="req_deadline_compact">Requests for period %1$s by %2$s</string>',
                '    <string name="req_deadline_compact">Requests for period %1$s by %2$s</string>\n'
                '    <string name="req_deadline_compact_no_label">Requests for next period by %1$s</string>',
            ),
        ],
    ),
    (
        "app/src/main/res/values-fi/strings.xml",
        [
            (
                '    <string name="req_deadline_compact">Toiveet jaksolle %1$s %2$s mennessä</string>',
                '    <string name="req_deadline_compact">Toiveet jaksolle %1$s %2$s mennessä</string>\n'
                '    <string name="req_deadline_compact_no_label">Toiveet seuraavalle jaksolle %1$s mennessä</string>',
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

    for fname, fn in [
        ("ShiftDomainUtils.kt", patch_shift_domain_utils),
        ("DemoModeHelper.kt", patch_demo_mode_helper),
        ("MainActivity.kt", patch_main_activity),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    for rel, pairs in SIMPLE_REPLACEMENTS:
        p = root / rel
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        text, nl = read_text_keep_nl(p)
        orig = text
        for old_s, new_s in pairs:
            if new_s in text:
                continue
            if old_s in text:
                text = text.replace(old_s, new_s)
        if text != orig:
            write_text_keep_nl(p, text, nl)
            print(f"  [PÄIVITETTY] {p.name}")
            changed += 1
        else:
            print(f"  [OK - jo sovellettu] {p.name}")

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
