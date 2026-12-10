#!/usr/bin/env python3
# Numeron Vuorovahti - Korjaa `day.comments`-käännösvirhe + tallentaa Numeronin vuorokommentit hakuun (patch.py)
#
# 1. NumeronCacheStore.kt:
#    - Lisää kevyen `vv_numeron_comments.json` -välimuistin (`saveNumeronComments` / `loadNumeronComments`),
#      koska Numeronin kuukausinäkymän `CalendarDisplayDay` sisältää vain `hasCommentCircle`-lipun ja
#      varsinaiset kommenttitekstit tulevat viikkolistan `DayListEntry.comments`-kentästä.
# 2. NativeShiftsWeekListSheet.kt:
#    - Tallentaa haetut viikkolistan kommentit `NumeronCacheStore.saveNumeronComments(context, list)`-
#      metodilla taustasäikeellä aina kun viikkolista avataan.
# 3. NativeShiftsSearchSheet.kt:
#    - Korvaa virheelliset `day.comments`-viittaukset `loadedNumeronCommentsMap[d].orEmpty()`-haulla,
#      lataa kommentit taustasäikeellä ja pitää omat (`✎ Oma: …`) ja Numeronin (`Numeron: …`)
#      kommentit selkeästi erillään.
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


CACHE_COMMENTS_METHODS = r'''    private fun numeronCommentsCacheFile(context: Context): File =
        File(context.applicationContext.cacheDir, "vv_numeron_comments.json")

    fun saveNumeronComments(context: Context, entries: List<DayListEntry>) {
        if (DemoModeHelper.isDemoEnabled(context) || entries.isEmpty()) return
        try {
            val file = numeronCommentsCacheFile(context)
            val root = if (file.exists()) {
                try { JSONObject(file.readText(Charsets.UTF_8)) } catch (_: Exception) { JSONObject() }
            } else {
                JSONObject()
            }
            var changed = false
            for (e in entries) {
                val key = e.date.toString()
                val cleaned = e.comments.map { it.trim() }.filter { it.isNotEmpty() }
                if (cleaned.isNotEmpty()) {
                    val arr = JSONArray()
                    cleaned.forEach { arr.put(it) }
                    val newStr = arr.toString()
                    if (root.optJSONArray(key)?.toString() != newStr) {
                        root.put(key, arr)
                        changed = true
                    }
                } else if (root.has(key)) {
                    root.remove(key)
                    changed = true
                }
            }
            if (changed) {
                writeFileAtomically(file, root.toString())
            }
        } catch (_: Exception) {
        }
    }

    fun loadNumeronComments(context: Context): Map<LocalDate, List<String>> {
        if (DemoModeHelper.isDemoEnabled(context)) return emptyMap()
        return try {
            val file = numeronCommentsCacheFile(context)
            if (!file.exists()) return emptyMap()
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val out = LinkedHashMap<LocalDate, List<String>>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val d = try { LocalDate.parse(k) } catch (_: Exception) { continue }
                val arr = root.optJSONArray(k) ?: continue
                val list = ArrayList<String>(arr.length())
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i, "").trim()
                    if (s.isNotEmpty()) list.add(s)
                }
                if (list.isNotEmpty()) out[d] = list
            }
            out
        } catch (_: Exception) {
            emptyMap()
        }
    }
'''


def patch_cache_store(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "fun loadNumeronComments(" in text:
        print("  [OK - jo sovellettu] NumeronCacheStore.kt")
        return False

    anchor = "    fun getMonthCacheSavedAtMs(context: Context, year: Int, month: Int): Long {"
    if anchor not in text:
        print("  [VIRHE] getMonthCacheSavedAtMs-ankkuria ei löytynyt: NumeronCacheStore.kt")
        return False
    text = text.replace(anchor, CACHE_COMMENTS_METHODS + "\n" + anchor, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronCacheStore.kt")
        return True
    return False


def patch_week_list_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "NumeronCacheStore.saveNumeronComments(" in text:
        print("  [OK - jo sovellettu] NativeShiftsWeekListSheet.kt")
        return False

    old_block = """            val cachedUserRequests = withContext(Dispatchers.IO) {
                ShiftRequestsHelper.loadDistinctUserRequests(context)
            }"""
    new_block = """            val cachedUserRequests = withContext(Dispatchers.IO) {
                if (list != null) {
                    NumeronCacheStore.saveNumeronComments(context, list)
                }
                ShiftRequestsHelper.loadDistinctUserRequests(context)
            }"""
    if old_block not in text:
        print("  [VIRHE] cachedUserRequests-ankkuria ei löytynyt: NativeShiftsWeekListSheet.kt")
        return False
    text = text.replace(old_block, new_block, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsWeekListSheet.kt")
        return True
    return False


def patch_search_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "loadedNumeronCommentsMap" in text and "day.comments" not in text and "day?.comments" not in text:
        print("  [OK - jo sovellettu] NativeShiftsSearchSheet.kt")
        return False

    # 1. Declare loadedNumeronCommentsMap
    old_decl = "    var loadedRequestsList: List<PersonRequestItem> = emptyList()"
    new_decl = (
        "    var loadedRequestsList: List<PersonRequestItem> = emptyList()\n"
        "    var loadedNumeronCommentsMap: Map<LocalDate, List<String>> = emptyMap()"
    )
    if old_decl in text and "var loadedNumeronCommentsMap" not in text:
        text = text.replace(old_decl, new_decl, 1)

    # 2. Include loadedNumeronCommentsMap.keys in text search allDates
    old_all_dates = """            val allDates = LinkedHashSet<LocalDate>().apply {
                addAll(loadedDaysMap.keys)
                addAll(loadedNotesMap.keys)
                addAll(loadedCompsMap.keys)
            }"""
    new_all_dates = """            val allDates = LinkedHashSet<LocalDate>().apply {
                addAll(loadedDaysMap.keys)
                addAll(loadedNotesMap.keys)
                addAll(loadedCompsMap.keys)
                addAll(loadedNumeronCommentsMap.keys)
            }"""
    if old_all_dates in text:
        text = text.replace(old_all_dates, new_all_dates, 1)

    # 3. Replace `for (c in day.comments)` with `for (c in loadedNumeronCommentsMap[d].orEmpty())`
    text = text.replace("for (c in day.comments) {", "for (c in loadedNumeronCommentsMap[d].orEmpty()) {")

    # 4. Replace `day.comments.isNotEmpty()` and `day?.comments.orEmpty()` in NOTES filter
    old_notes_dates = """            val noteDates = LinkedHashSet<LocalDate>().apply {
                addAll(loadedNotesMap.keys)
                loadedDaysMap.forEach { (d, day) ->
                    if (day.hasCommentCircle || day.comments.isNotEmpty()) add(d)
                }
            }.sortedDescending()"""
    new_notes_dates = """            val noteDates = LinkedHashSet<LocalDate>().apply {
                addAll(loadedNotesMap.keys)
                addAll(loadedNumeronCommentsMap.keys)
                loadedDaysMap.forEach { (d, day) ->
                    if (day.hasCommentCircle) add(d)
                }
            }.sortedDescending()"""
    if old_notes_dates in text:
        text = text.replace(old_notes_dates, new_notes_dates, 1)

    text = text.replace(
        "val numeronComments = day?.comments.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }",
        "val numeronComments = loadedNumeronCommentsMap[d].orEmpty().map { it.trim() }.filter { it.isNotEmpty() }",
    )

    # 5. Load Numeron comments in background IO block
    old_collect = """            val allReqs = ShiftRequestsHelper.loadDistinctUserRequests(context)
            arrayOf<Any>(map, monthsWithData, horizon, allNotes, allComps, allReqs)"""
    new_collect = """            val allReqs = ShiftRequestsHelper.loadDistinctUserRequests(context)
            val allNumeronComments = NumeronCacheStore.loadNumeronComments(context)
            arrayOf<Any>(map, monthsWithData, horizon, allNotes, allComps, allReqs, allNumeronComments)"""
    if old_collect in text:
        text = text.replace(old_collect, new_collect, 1)

    old_unpack = """            @Suppress("UNCHECKED_CAST")
            loadedRequestsList = collected[5] as List<PersonRequestItem>"""
    new_unpack = """            @Suppress("UNCHECKED_CAST")
            loadedRequestsList = collected[5] as List<PersonRequestItem>
            @Suppress("UNCHECKED_CAST")
            loadedNumeronCommentsMap = collected[6] as Map<LocalDate, List<String>>"""
    if old_unpack in text:
        text = text.replace(old_unpack, new_unpack, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsSearchSheet.kt")
        return True
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0
    for fname, fn in [
        ("NumeronCacheStore.kt", patch_cache_store),
        ("NativeShiftsWeekListSheet.kt", patch_week_list_sheet),
        ("NativeShiftsSearchSheet.kt", patch_search_sheet),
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
