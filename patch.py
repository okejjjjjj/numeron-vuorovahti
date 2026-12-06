#!/usr/bin/env python3
# Numeron Vuorovahti - Kotiyksikköehdotusten pilkkominen pienemmiksi paloiksi (patch.py)
#
# 1. ShiftDomainUtils.kt:
#    - Lisää extractSuggestedUnitTokens(locations, maxCount = 14): pilkkoo vuorojen sijaintinimet
#      (esim. "Outokumpu Onni" -> "Onni", "Outokumpu", "Outokumpu Onni"; "K-talo / Osasto A2" ->
#      "A2", "Osasto", "K-talo", "Osasto A2", "K-talo / Osasto A2") sekä erotinmerkeillä että
#      yksittäisiksi sanoiksi, suodattaa pelkät numerot ja lyhyet täytesanat ja järjestää yleisimmät
#      sekä lyhyet palat ensimmäisiksi
# 2. SettingsDialogHelper.kt:
#    - Korvaa suggestedUnits-kokoamisen ShiftDomainUtils.extractSuggestedUnitTokens()-kutsulla
#    - Käyttää varapolkuna myös kuukausivälimuistia (NumeronCacheStore.loadMonthDisplayCache),
#      mikäli kalenterivälimuistissa ei vielä ole vuoroja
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

    old_regex_anchor = '    val MULTI_SPACE_REGEX = Regex("\\\\s+")'
    new_regex_block = (
        '    val MULTI_SPACE_REGEX = Regex("\\\\s+")\n'
        '    private val UNIT_SEGMENT_SPLIT_REGEX = Regex("(?:\\\\s+[-–—]\\\\s+|[/,;|•·()]+)")\n'
        '    private val UNIT_WORD_SPLIT_REGEX = Regex("[\\\\s_]+")\n'
        '    private val UNIT_STOP_WORDS = setOf("ja", "tai", "sekä", "the", "and", "for", "with")'
    )
    if "UNIT_SEGMENT_SPLIT_REGEX" not in text and old_regex_anchor in text:
        text = text.replace(old_regex_anchor, new_regex_block, 1)

    old_norm_end = """    fun normalizeUnitToken(raw: String): String {
        val noLeadingNums = raw.replace(LEADING_NUMS_REGEX, " ")
        return noLeadingNums.lowercase()
            .replace(NON_ALNUM_REGEX, " ")
            .trim()
            .replace(MULTI_SPACE_REGEX, " ")
    }"""

    new_norm_and_extract = old_norm_end + """

    fun extractSuggestedUnitTokens(locations: Iterable<String>, maxCount: Int = 14): List<String> {
        // norm -> Triple(näyttöteksti, esiintymiskerrat, sanojen määrä)
        val counts = LinkedHashMap<String, Triple<String, Int, Int>>()
        for (rawLoc in locations) {
            val cleanFull = rawLoc.replace(LEADING_NUMS_REGEX, "").trim()
            if (cleanFull.length < 2) continue

            val perShift = LinkedHashMap<String, Pair<String, Int>>()

            fun register(rawPart: String, isSingleWord: Boolean) {
                val trimmed = rawPart
                    .replace(LEADING_NUMS_REGEX, "")
                    .trim()
                    .trim('-', '–', '—', '.', ',', ':', ';', '(', ')', '/')
                    .replace(MULTI_SPACE_REGEX, " ")
                    .trim()
                val norm = normalizeUnitToken(trimmed)
                if (trimmed.length < 2 || norm.length < 2) return
                if (isSingleWord) {
                    if (norm in UNIT_STOP_WORDS) return
                    if (norm.length < 3 && norm.none { it.isDigit() }) return
                }
                val wordCount = norm.split(' ').count { it.isNotEmpty() }
                if (!perShift.containsKey(norm)) {
                    perShift[norm] = trimmed to wordCount
                }
            }

            register(cleanFull, isSingleWord = false)
            for (seg in cleanFull.split(UNIT_SEGMENT_SPLIT_REGEX)) {
                val s = seg.trim()
                if (s.isEmpty()) continue
                val segIsSingle = !s.contains(' ') && !s.contains('_')
                register(s, isSingleWord = segIsSingle)
                for (w in s.split(UNIT_WORD_SPLIT_REGEX)) {
                    if (w.isNotEmpty()) {
                        register(w, isSingleWord = true)
                    }
                }
            }

            for ((norm, pair) in perShift) {
                val prev = counts[norm]
                counts[norm] = if (prev == null) {
                    Triple(pair.first, 1, pair.second)
                } else {
                    Triple(prev.first, prev.second + 1, prev.third)
                }
            }
        }

        return counts.values
            .sortedWith(
                compareByDescending<Triple<String, Int, Int>> { it.second }
                    .thenBy { it.third > 1 }
                    .thenBy { it.first.length }
                    .thenBy { it.first.lowercase() }
            )
            .map { it.first }
            .take(maxCount)
    }"""

    if "fun extractSuggestedUnitTokens(" not in text and old_norm_end in text:
        text = text.replace(old_norm_end, new_norm_and_extract, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftDomainUtils.kt: lisätty extractSuggestedUnitTokens()")
        return True
    print("  [OK - jo sovellettu] ShiftDomainUtils.kt")
    return False


# 2. SettingsDialogHelper.kt
def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import java.time.YearMonth")

    old_block = """            val suggestedUnits = withContext(Dispatchers.IO) {
                val srcShifts = if (isDemoActive) {
                    DemoModeHelper.generateDemoWorkShifts(context)
                } else {
                    CalendarSyncHelper.loadCachedShifts(context).orEmpty()
                }
                val counts = LinkedHashMap<String, Pair<String, Int>>()
                for (sh in srcShifts) {
                    if (sh.isAllDayLeave || sh.location.isBlank()) continue
                    val clean = sh.location.replace(NativeShiftsView.LEADING_NUMS_REGEX, "").trim()
                    val norm = ShiftDomainUtils.normalizeUnitToken(clean)
                    if (clean.length < 2 || norm.length < 2) continue
                    val prev = counts[norm]
                    counts[norm] = if (prev == null) clean to 1 else prev.first to (prev.second + 1)
                }
                counts.values
                    .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first.lowercase() })
                    .map { it.first }
                    .take(8)
            }"""

    new_block = """            val suggestedUnits = withContext(Dispatchers.IO) {
                val locations = ArrayList<String>()
                val srcShifts = if (isDemoActive) {
                    DemoModeHelper.generateDemoWorkShifts(context)
                } else {
                    CalendarSyncHelper.loadCachedShifts(context).orEmpty()
                }
                for (sh in srcShifts) {
                    if (!sh.isAllDayLeave && sh.location.isNotBlank()) {
                        locations.add(sh.location)
                    }
                }
                if (!isDemoActive && locations.isEmpty()) {
                    val curYm = YearMonth.now()
                    for (ym in listOf(curYm.minusMonths(1), curYm, curYm.plusMonths(1))) {
                        val mc = NumeronCacheStore.loadMonthDisplayCache(context, ym.year, ym.monthValue) ?: continue
                        for (day in mc.days.values) {
                            for (sh in day.shifts) {
                                if (sh.location.isNotBlank()) {
                                    locations.add(sh.location)
                                }
                            }
                        }
                    }
                }
                ShiftDomainUtils.extractSuggestedUnitTokens(locations, maxCount = 14)
            }"""

    if "ShiftDomainUtils.extractSuggestedUnitTokens(" not in text and old_block in text:
        text = text.replace(old_block, new_block, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt: kotiyksikköehdotukset pilkotaan paloiksi")
        return True
    print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    for fname, fn in [
        ("ShiftDomainUtils.kt", patch_shift_domain_utils),
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"  [VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        print(f"Käsitellään: {p.relative_to(root)}")
        if fn(p):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
