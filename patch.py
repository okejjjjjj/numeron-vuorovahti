#!/usr/bin/env python3
# Numeron Vuorovahti - Kotiosaston paikkakunnan automaattinen päättely & paikkakuntien suodatus ehdotuksista (patch.py)
#
# 1. FinnishMunicipalities.kt:
#    - Lisää isMunicipality(text: String): Boolean -tarkistuksen.
# 2. ShiftDomainUtils.kt:
#    - extractSuggestedUnitTokens(): suodattaa pelkät Suomen paikkakunnat pois kotiosaston
#      ehdotuksista (esim. "Outokumpu" ei enää näy omana kotiosastoehdotuksena).
#    - resolveHomeMunicipalities(): jos kotiosasto-kentässä ei ole kunnan nimeä (esim. pelkkä
#      "Onni"), päättelee kotipaikkakunnan automaattisesti kotiosastoon osuvista vuoroista
#      (esim. "Outokumpu Onni" -> "outokumpu") kevyellä muistivälimuistilla.
#    - formatDisplayLocation(): käyttää resolveHomeMunicipalities()-funktiota, jolloin
#      kotipaikkakunta suodattuu pois kaikista vuoronäkymistä myös silloin, kun kotiosastoksi
#      on asetettu pelkkä yksikön nimi.
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
import sys
from pathlib import Path

IS_MUNICIPALITY_FN = """    fun isMunicipality(text: String): Boolean {
        val norm = text.trim().lowercase()
        return norm.isNotEmpty() && norm in LOWER_SET
    }

"""

INFER_HELPERS = """    @Volatile
    private var cachedInferredHomeKey: String = ""
    @Volatile
    private var cachedInferredHomeAtMs: Long = 0L
    @Volatile
    private var cachedInferredHomeMunicipalities: Set<String> = emptySet()

    private fun resolveHomeMunicipalities(context: Context, homeUnitRaw: String): Set<String> {
        val homeTrimmed = homeUnitRaw.trim()
        if (homeTrimmed.isEmpty()) return emptySet()

        val direct = FinnishMunicipalities.extractMunicipalities(homeTrimmed)
        if (direct.isNotEmpty()) return direct

        val isDemo = DemoModeHelper.isDemoEnabled(context)
        val cacheKey = "$isDemo|${homeTrimmed.lowercase()}"
        val nowMs = System.currentTimeMillis()
        if (cachedInferredHomeKey == cacheKey && (nowMs - cachedInferredHomeAtMs) < 30_000L) {
            return cachedInferredHomeMunicipalities
        }

        val found = LinkedHashSet<String>()
        try {
            val shifts = if (isDemo) {
                DemoModeHelper.generateDemoWorkShifts(context)
            } else {
                CalendarSyncHelper.loadCachedShifts(context).orEmpty()
            }
            for (sh in shifts) {
                if (sh.isAllDayLeave || sh.location.isBlank()) continue
                if (!isOtherLocation(homeTrimmed, sh.location, sh.title)) {
                    found.addAll(FinnishMunicipalities.extractMunicipalities(sh.location))
                }
            }
            if (!isDemo && found.isEmpty()) {
                val curYm = java.time.YearMonth.now()
                for (ym in listOf(curYm.minusMonths(1), curYm, curYm.plusMonths(1))) {
                    val mc = NumeronCacheStore.loadMonthDisplayCache(context, ym.year, ym.monthValue) ?: continue
                    for (day in mc.days.values) {
                        for (sh in day.shifts) {
                            if (sh.location.isBlank()) continue
                            if (!isOtherLocation(homeTrimmed, sh.location, sh.rawTitle)) {
                                found.addAll(FinnishMunicipalities.extractMunicipalities(sh.location))
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }

        cachedInferredHomeKey = cacheKey
        cachedInferredHomeAtMs = nowMs
        cachedInferredHomeMunicipalities = found
        return found
    }

    fun formatDisplayLocation(
        context: Context,
        locationRaw: String,
        homeUnitRaw: String = DemoModeHelper.resolveHomeUnitName(context)
    ): String {
        val trimmed = locationRaw.trim()
        if (trimmed.isEmpty()) return ""
        val homeTrimmed = homeUnitRaw.trim()
        if (homeTrimmed.isEmpty()) return trimmed

        val homeMunicipalities = resolveHomeMunicipalities(context, homeTrimmed)
        if (homeMunicipalities.isEmpty()) return trimmed

        val locMunicipalities = FinnishMunicipalities.extractMunicipalities(trimmed)
        val matching = locMunicipalities.intersect(homeMunicipalities)
        if (matching.isEmpty()) return trimmed

        return FinnishMunicipalities.stripMunicipalities(trimmed, matching)
    }"""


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


def patch_municipalities(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "fun isMunicipality(" not in text:
        anchor = "    fun extractMunicipalities(text: String): Set<String>"
        if anchor in text:
            text = text.replace(anchor, IS_MUNICIPALITY_FN + anchor, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] FinnishMunicipalities.kt")
        return True
    print("  [OK - jo sovellettu] FinnishMunicipalities.kt")
    return False


def patch_shift_domain_utils(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Suodata pelkät paikkakunnat pois kotiosaston ehdotuksista
    old_reg_check = """                val norm = normalizeUnitToken(trimmed)
                if (trimmed.length < 2 || norm.length < 2) return"""
    new_reg_check = """                val norm = normalizeUnitToken(trimmed)
                if (trimmed.length < 2 || norm.length < 2) return
                if (FinnishMunicipalities.isMunicipality(trimmed)) return"""
    if "if (FinnishMunicipalities.isMunicipality(trimmed)) return" not in text and old_reg_check in text:
        text = text.replace(old_reg_check, new_reg_check, 1)

    # 2. Päivitä tai lisää resolveHomeMunicipalities + formatDisplayLocation
    if "private fun resolveHomeMunicipalities(" not in text:
        existing_fmt_re = re.compile(
            r"""    fun formatDisplayLocation\(
        context: Context,
        locationRaw: String,
        homeUnitRaw: String = DemoModeHelper\.resolveHomeUnitName\(context\)
    \): String \{.*?    \}""",
            re.DOTALL,
        )
        if existing_fmt_re.search(text):
            text = existing_fmt_re.sub(lambda _: INFER_HELPERS, text, count=1)
        else:
            anchor = "    fun isOtherLocation(homeUnitRaw: String, vararg candidatesRaw: String): Boolean {"
            if anchor in text:
                text = text.replace(anchor, INFER_HELPERS + "\n\n" + anchor, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftDomainUtils.kt")
        return True
    print("  [OK - jo sovellettu] ShiftDomainUtils.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    m_path = pkg / "FinnishMunicipalities.kt"
    if not m_path.exists():
        print("[VIRHE] FinnishMunicipalities.kt ei löytynyt.")
        return 1
    if patch_municipalities(m_path):
        changed += 1

    s_path = pkg / "ShiftDomainUtils.kt"
    if not s_path.exists():
        print("[VIRHE] ShiftDomainUtils.kt ei löytynyt.")
        return 1
    if patch_shift_domain_utils(s_path):
        changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
