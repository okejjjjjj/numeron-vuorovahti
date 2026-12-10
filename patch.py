#!/usr/bin/env python3
# Numeron Vuorovahti - Demotilan menneet toiveet & kotiyksikön tunnistus kieltä vaihtaessa (patch.py)
#
# 1. DemoModeHelper.kt:
#    - resolveHomeUnitName(): kun demotila on päällä ja tallennettu kotiyksikkö vastaa
#      joko suomen- ("Keskusyksikkö Helmi") tai englanninkielistä ("Central Care Unit Helmi")
#      oletusyksikköä, palautetaan aina aktiivisen kielen mukainen nimi. Näin kielen vaihto
#      suomesta englanniksi (tai päinvastoin) tunnistaa kotiyksikön oikein.
#    - generateDemoRequests(): lisää kaksi mennyttä demotoivetta (hyväksytty vapaapäivä
#      8 pv sitten sekä hylätty iltavuorotoive 16 pv sitten).
# 2. NativeRequestsView.kt:
#    - Suodattaa demotilassa Aktiiviset- ja Menneet-välilehdet päivämäärän perusteella
#      (Menneet = dateTo/dateFrom ennen tätä päivää, uusin ensin; Aktiiviset = tämä päivä
#      ja tulevat).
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


def patch_demo_mode_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Language-aware default demo home unit resolution
    old_home = """    fun resolveHomeUnitName(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return if (isDemoEnabled(context)) {
            prefs.getString(KEY_DEMO_HOME_UNIT, null)?.takeIf { it.isNotBlank() }
                ?: str(context, R.string.ui_121a8b54)
        } else {
            prefs.getString("home_unit_name", "").orEmpty()
        }
    }"""

    new_home = """    fun resolveHomeUnitName(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return if (isDemoEnabled(context)) {
            val saved = prefs.getString(KEY_DEMO_HOME_UNIT, null)?.trim().orEmpty()
            val defaultFi = strByLang(context, false, R.string.ui_121a8b54)
            val defaultEn = strByLang(context, true, R.string.ui_121a8b54)
            if (saved.isEmpty() || saved.equals(defaultFi, ignoreCase = true) || saved.equals(defaultEn, ignoreCase = true)) {
                str(context, R.string.ui_121a8b54)
            } else {
                saved
            }
        } else {
            prefs.getString("home_unit_name", "").orEmpty()
        }
    }"""

    if "val defaultFi = strByLang(context, false, R.string.ui_121a8b54)" not in text and old_home in text:
        text = text.replace(old_home, new_home, 1)

    # 2. Add past demo requests (approved & rejected)
    old_defaults_end = """                approvedBy = "",
                approvedDateMs = null
            )
        ).filter { it.id !in deletedIds && it.id !in customIds }"""

    new_defaults_end = """                approvedBy = "",
                approvedDateMs = null
            ),
            PersonRequestItem(
                id = 3,
                type = str(context, R.string.ui_165e7136),
                dateFrom = today.minusDays(8),
                dateTo = today.minusDays(8),
                timeFromText = "",
                timeToText = "",
                info = "",
                statusCode = 50,
                statusDescription = str(context, R.string.req_status_approved),
                belongsToSeries = false,
                approvedBy = "esimies@organisaatio.fi",
                approvedDateMs = nowMs - 86_400_000L * 14
            ),
            PersonRequestItem(
                id = 4,
                type = str(context, R.string.demo_req_type_evening),
                dateFrom = today.minusDays(16),
                dateTo = today.minusDays(16),
                timeFromText = "",
                timeToText = "",
                info = "",
                statusCode = 80,
                statusDescription = str(context, R.string.req_status_rejected),
                belongsToSeries = false,
                approvedBy = "esimies@organisaatio.fi",
                approvedDateMs = nowMs - 86_400_000L * 21
            )
        ).filter { it.id !in deletedIds && it.id !in customIds }"""

    if "dateFrom = today.minusDays(8)" not in text and old_defaults_end in text:
        text = text.replace(old_defaults_end, new_defaults_end, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] DemoModeHelper.kt")
        return True
    print("  [OK - jo sovellettu] DemoModeHelper.kt")
    return False


def patch_requests_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_demo_render = """            val demoItems = DemoModeHelper.generateDemoRequests(context)
            renderRequestsIfChanged(if (filter == "removed") emptyList() else demoItems)"""

    new_demo_render = """            val demoItems = DemoModeHelper.generateDemoRequests(context)
            val today = LocalDate.now()
            val filteredDemo = when (filter) {
                "removed" -> emptyList()
                "old" -> demoItems
                    .filter { (it.dateTo ?: it.dateFrom)?.isBefore(today) == true }
                    .sortedByDescending { it.dateFrom ?: LocalDate.MIN }
                else -> demoItems
                    .filter { (it.dateTo ?: it.dateFrom)?.isBefore(today) != true }
            }
            renderRequestsIfChanged(filteredDemo)"""

    if "val filteredDemo = when (filter)" not in text and old_demo_render in text:
        text = text.replace(old_demo_render, new_demo_render, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeRequestsView.kt")
        return True
    print("  [OK - jo sovellettu] NativeRequestsView.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0
    for fname, fn in [
        ("DemoModeHelper.kt", patch_demo_mode_helper),
        ("NativeRequestsView.kt", patch_requests_view),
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
