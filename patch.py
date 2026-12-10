#!/usr/bin/env python3
# Numeron Vuorovahti - Vaihe 2: FinnishMunicipalities.kt optimointi & taivutusmuodot (patch.py)
#
# 1. Esikompiloi monisanaisten kuntien (MULTI_WORD_LOWER) Regex-oliot kerran käynnistyksessä.
# 2. Lisää ConcurrentHashMap-välimuistin stripMunicipalities()-funktion Regex-olioille,
#    jottei uusia säännöllisiä lausekkeita kompiloida joka kortin piirrossa.
# 3. Lisää tuen suomenkielisten kuntien yleisimmille taivutusmuodoille (genetiivi ja
#    paikallissijat, esim. Outokummun, Joensuun, Kuopion, Helsingin, Kontiolahden,
#    Polvijärven, Liperin, Kiteen, Nurmeksen, Heinäveden) sekä isMunicipality()-,
#    extractMunicipalities()- että stripMunicipalities()-funktioissa.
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


NEW_TAIL = """    private val LOWER_SET: Set<String> = ALL.map { it.lowercase() }.toSet()
    private val MULTI_WORD_REGEXES: List<Pair<String, Regex>> = LOWER_SET
        .filter { it.contains(" ") }
        .sortedByDescending { it.length }
        .map { mw ->
            mw to Regex("(?<![\\\\p{L}\\\\p{N}])${Regex.escape(mw)}(?![\\\\p{L}\\\\p{N}])")
        }
    private val WORD_SPLIT_REGEX = Regex("[^\\\\p{L}\\\\p{N}-]+")
    private val LEADING_SEP_REGEX = Regex("^[\\\\s,;:|/–—-]+")
    private val TRAILING_SEP_REGEX = Regex("[\\\\s,;:|/–—-]+$")
    private val MULTI_SPACE_REGEX = Regex("\\\\s{2,}")

    private val CASE_SUFFIXES_BACK = listOf("n", "ssa", "sta", "lla", "lta", "lle")
    private val CASE_SUFFIXES_FRONT = listOf("n", "ssä", "stä", "llä", "ltä", "lle")
    private val BACK_VOWELS = setOf('a', 'o', 'u')

    private val SPECIAL_STEMS: Map<String, List<String>> = mapOf(
        "tampere" to listOf("tamperee"),
        "turku" to listOf("turu"),
        "juuka" to listOf("juua"),
        "nurmes" to listOf("nurmekse"),
        "varkaus" to listOf("varkaude"),
        "uusikaupunki" to listOf("uudenkaupungi"),
        "kristiinankaupunki" to listOf("kristiinankaupungi"),
        "hanko" to listOf("hango"),
        "helsinki" to listOf("helsingi"),
        "espoo" to listOf("espoo"),
        "porvoo" to listOf("porvoo"),
        "kitee" to listOf("kitee"),
        "kerava" to listOf("kerava"),
        "imatra" to listOf("imatra"),
        "kajaani" to listOf("kajaani")
    )

    private fun buildStems(base: String): List<String> {
        val stems = LinkedHashSet<String>()
        stems.add(base)
        SPECIAL_STEMS[base]?.let { stems.addAll(it) }

        when {
            base.endsWith("järvi") -> stems.add(base.dropLast(1) + "e")
            base.endsWith("lahti") -> stems.add(base.dropLast(2) + "de")
            base.endsWith("koski") -> stems.add(base.dropLast(1) + "e")
            base.endsWith("joki") -> stems.add(base.dropLast(2) + "e")
            base.endsWith("mäki") -> stems.add(base.dropLast(2) + "e")
            base.endsWith("niemi") -> stems.add(base.dropLast(1) + "e")
            base.endsWith("salmi") -> stems.add(base.dropLast(1) + "e")
            base.endsWith("saari") -> stems.add(base.dropLast(1) + "e")
            base.endsWith("vesi") -> stems.add(base.dropLast(2) + "de")
            base.endsWith("nummi") -> stems.add(base.dropLast(1) + "e")
            base.endsWith("lampi") -> {
                stems.add(base.dropLast(2) + "mi")
                stems.add(base.dropLast(1) + "e")
            }
            base.endsWith("kumpu") -> stems.add(base.dropLast(2) + "mu")
            base.endsWith("ranta") -> stems.add(base.dropLast(2) + "na")
            base.endsWith("linna") -> stems.add(base)
            base.endsWith("nen") && base.length >= 6 -> stems.add(base.dropLast(3) + "se")
            base.endsWith("kki") && base.length >= 5 -> stems.add(base.dropLast(2) + "i")
            base.endsWith("kka") && base.length >= 5 -> stems.add(base.dropLast(2) + "a")
            base.endsWith("kkä") && base.length >= 5 -> stems.add(base.dropLast(2) + "ä")
            base.endsWith("ppi") && base.length >= 5 -> stems.add(base.dropLast(2) + "i")
            base.endsWith("tta") && base.length >= 5 -> stems.add(base.dropLast(2) + "a")
            base.endsWith("ttä") && base.length >= 5 -> stems.add(base.dropLast(2) + "ä")
            base.endsWith("nki") && base.length >= 5 -> stems.add(base.dropLast(2) + "gi")
        }
        return stems.toList()
    }

    private val INFLECTED_TO_BASE: Map<String, String> by lazy {
        val map = HashMap<String, String>(LOWER_SET.size * 8)
        for (base in LOWER_SET) {
            map[base] = base
            if (base.contains(" ") || base.length < 3) continue
            val suffixes = if (base.any { it in BACK_VOWELS }) CASE_SUFFIXES_BACK else CASE_SUFFIXES_FRONT
            for (stem in buildStems(base)) {
                for (suf in suffixes) {
                    val form = stem + suf
                    if (form.length >= 4 && !map.containsKey(form)) {
                        map[form] = base
                    }
                }
            }
        }
        map
    }

    private val BASE_TO_FORMS: Map<String, List<String>> by lazy {
        val grouped = HashMap<String, MutableList<String>>(LOWER_SET.size)
        for ((form, base) in INFLECTED_TO_BASE) {
            grouped.getOrPut(base) { ArrayList() }.add(form)
        }
        grouped.mapValues { (_, list) -> list.sortedByDescending { it.length } }
    }

    private val stripRegexCache = java.util.concurrent.ConcurrentHashMap<String, Regex>()

    private fun stripRegexFor(municipality: String): Regex {
        val key = municipality.lowercase()
        return stripRegexCache.computeIfAbsent(key) { k ->
            val forms = BASE_TO_FORMS[k] ?: listOf(k)
            val pattern = forms.joinToString("|") { Regex.escape(it) }
            Regex("(?i)(?<![\\\\p{L}\\\\p{N}])(?:$pattern)(?![\\\\p{L}\\\\p{N}])")
        }
    }

    fun isMunicipality(text: String): Boolean {
        val norm = text.trim().lowercase()
        return norm.isNotEmpty() && norm in INFLECTED_TO_BASE
    }

    fun extractMunicipalities(text: String): Set<String> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptySet()
        val lower = trimmed.lowercase()
        val found = LinkedHashSet<String>()

        for ((mw, re) in MULTI_WORD_REGEXES) {
            if (re.containsMatchIn(lower)) {
                found.add(mw)
            }
        }
        for (token in lower.split(WORD_SPLIT_REGEX)) {
            if (token.length >= 2) {
                val base = INFLECTED_TO_BASE[token]
                if (base != null) {
                    found.add(base)
                }
            }
        }
        return found
    }

    fun stripMunicipalities(locationRaw: String, municipalitiesToStrip: Set<String>): String {
        val trimmed = locationRaw.trim()
        if (trimmed.isEmpty() || municipalitiesToStrip.isEmpty()) return trimmed

        var result = trimmed
        for (m in municipalitiesToStrip.sortedByDescending { it.length }) {
            result = stripRegexFor(m).replace(result, " ")
        }
        result = result
            .replace(MULTI_SPACE_REGEX, " ")
            .replace(LEADING_SEP_REGEX, "")
            .replace(TRAILING_SEP_REGEX, "")
            .trim()

        return result.ifEmpty { trimmed }
    }
}
"""


def patch_finnish_municipalities(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "private val stripRegexCache =" in text and "INFLECTED_TO_BASE" in text:
        print("  [OK - jo sovellettu] FinnishMunicipalities.kt")
        return False

    marker = "    private val LOWER_SET: Set<String> = ALL.map { it.lowercase() }.toSet()"
    idx = text.find(marker)
    if idx < 0:
        print("  [VIRHE] Ankkuria ei löytynyt: FinnishMunicipalities.kt")
        return False

    text = text[:idx] + NEW_TAIL

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] FinnishMunicipalities.kt")
        return True
    print("  [OK - jo sovellettu] FinnishMunicipalities.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    target = root / "app/src/main/java/fi/numeron/vuorovahti/FinnishMunicipalities.kt"
    if not target.exists():
        print("[VIRHE] Tiedostoa ei löytynyt: FinnishMunicipalities.kt")
        return 1

    changed = 1 if patch_finnish_municipalities(target) else 0
    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
