#!/usr/bin/env python3
# Numeron Vuorovahti - Optimointi Osa 1/3: Domain-logiikan yhtenäistäminen, duplikaattien poisto & resurssisiivous (patch.py)
#
# 1. values/strings.xml & values-fi/strings.xml:
#    - Poistaa 2 käyttämätöntä avainta (`day_note_chip_add`, `day_note_chip_edit`).
# 2. ShiftDomainUtils.kt:
#    - Lisää keskitetyt apurit: `isOvernightShift`, `parsePositiveDecimal`,
#      `sharedSchedulesDir`, `fileProviderUri` ja `shareFileViaProvider`.
# 3. YearlyReportHelper.kt:
#    - Korvaa oman `classifyShiftKind()`-luokittelun `ShiftDomainUtils.classifyShift()`-kutsulla
#      (yhdenmukaistaa ilta- ja yövuororajat kalenterin ja jaksoyhteenvedon kanssa).
#    - Yhdistää CSV/PDF-tiedostojen jaon käyttämään `ShiftDomainUtils.shareFileViaProvider()`-apuria.
# 4. SettingsBackupManager.kt & ScheduleShareHelper.kt:
#    - Yhdistää `FileProvider` + `ACTION_SEND` -tiedostonjaon käyttämään `ShiftDomainUtils.shareFileViaProvider()`-apuria.
# 5. PeriodBalanceManager.kt:
#    - Yhdistää `ensureLoadedLocked()`/`importBaselinesJson()` -> `parseBaselineObject()`
#      ja `persistLocked()`/`exportBaselinesJson()` -> `serializeBaselinesLocked()` (~130 riviä duplikaattia pois).
# 6. DayNotesManager.kt:
#    - Yhdistää JSON-rakentamisen `buildNotesJsonLocked()`- ja `buildCompensationsJsonLocked()`-apureihin.
# 7. NativeShiftsView.kt & NativeShiftsGridRenderer.kt:
#    - Poistaa turhan `ShiftKind`-enumin ja käyttää suoraan `ShiftDomainUtils.ShiftCategory`-enumia.
#    - Korvaa paikallisen `isOvernightShift()`-funktion `ShiftDomainUtils.isOvernightShift()`-kutsulla.
# 8. NativeShiftsWeekListSheet.kt & ShiftSummaryCardsHelper.kt:
#    - Käyttää keskitettyjä `ShiftDomainUtils.isOvernightShift()`- ja `ShiftDomainUtils.parsePositiveDecimal()`-apureita.
#    - Yhdistää kahteen kertaan toistuvan sijainnin muotoilun `formatShiftLocationWithTag()`-apuriin.
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
import sys
from pathlib import Path


UNUSED_STRINGS = [
    "day_note_chip_add",
    "day_note_chip_edit",
]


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


def remove_import(text: str, imp: str) -> str:
    return text.replace(f"import {imp}\n", "")


SHIFT_DOMAIN_HELPERS = r'''    fun isOvernightShift(shift: CalendarDisplayShift): Boolean =
        shift.endMinutes in 1 until shift.startMinutes

    fun parsePositiveDecimal(raw: String?): Double? =
        raw.orEmpty().trim().replace(" ", "").replace(",", ".")
            .toDoubleOrNull()
            ?.takeIf { it > 0.0 && it.isFinite() }

    fun sharedSchedulesDir(context: Context): File =
        File(context.applicationContext.cacheDir, "shared_schedules").apply { mkdirs() }

    fun fileProviderUri(context: Context, file: File): Uri {
        val appCtx = context.applicationContext
        return FileProvider.getUriForFile(appCtx, "${appCtx.packageName}.fileprovider", file)
    }

    fun shareFileViaProvider(
        context: Context,
        file: File,
        mimeType: String,
        subject: String = file.name,
        chooserTitle: String = file.name
    ) {
        val appCtx = context.applicationContext
        val uri = fileProviderUri(appCtx, file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, subject)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val hostAct = context as? Activity
        val chooser = Intent.createChooser(intent, chooserTitle).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (hostAct == null) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        (hostAct ?: appCtx).startActivity(chooser)
    }
'''

PBM_PARSE_AND_SERIALIZE = r'''    private fun parseBaselineObject(obj: JSONObject, defaultUpdatedAtMs: Long): PeriodBaseline? {
        val start = try {
            LocalDate.parse(obj.optString("periodStart", ""))
        } catch (_: Exception) {
            return null
        }
        val end = try {
            LocalDate.parse(obj.optString("periodEnd", ""))
        } catch (_: Exception) {
            start.plusDays(ShiftDomainUtils.PERIOD_DAYS - 1L)
        }
        val months = mutableSetOf<String>()
        val mArr = obj.optJSONArray("capturedMonths")
        if (mArr != null) {
            for (j in 0 until mArr.length()) {
                val m = mArr.optString(j, "").trim()
                if (m.isNotEmpty()) months.add(m)
            }
        }
        val daysMap = LinkedHashMap<LocalDate, PlannedDayBaseline>()
        val dArr = obj.optJSONArray("plannedDays")
        if (dArr != null) {
            for (j in 0 until dArr.length()) {
                val dObj = dArr.optJSONObject(j) ?: continue
                val dDate = try {
                    LocalDate.parse(dObj.optString("date", ""))
                } catch (_: Exception) {
                    continue
                }
                val mins = dObj.optInt("minutes", 0)
                if (mins > 0) {
                    daysMap[dDate] = PlannedDayBaseline(
                        minutes = mins,
                        startText = dObj.optString("startText", ""),
                        endText = dObj.optString("endText", "")
                    )
                }
            }
        }
        val isFrozen = obj.optBoolean("isFrozen", false)
        val frozenPlan = obj.optInt("frozenPlannedMinutes", 0)
        val lastEff = if (obj.has("lastEffectiveMinutes") && !obj.isNull("lastEffectiveMinutes")) obj.optInt("lastEffectiveMinutes") else null
        val lastDiff = if (obj.has("lastDiffMinutes") && !obj.isNull("lastDiffMinutes")) obj.optInt("lastDiffMinutes") else null
        return PeriodBaseline(
            periodStart = start,
            periodEnd = end,
            plannedDays = daysMap,
            capturedMonths = months,
            manualOverride = obj.optBoolean("manualOverride", false),
            updatedAtMs = obj.optLong("updatedAtMs", defaultUpdatedAtMs),
            isFrozen = isFrozen,
            frozenPlannedMinutes = frozenPlan,
            lastEffectiveMinutes = lastEff,
            lastDiffMinutes = lastDiff,
            lastCreditedSickDays = obj.optInt("lastCreditedSickDays", 0),
            lastCreditedSickMinutes = obj.optInt("lastCreditedSickMinutes", 0)
        )
    }

    private fun serializeBaselinesLocked(): JSONArray {
        val arr = JSONArray()
        for (b in baselines.values.sortedBy { it.periodStart }) {
            val obj = JSONObject().apply {
                put("periodStart", b.periodStart.toString())
                put("periodEnd", b.periodEnd.toString())
                put("manualOverride", b.manualOverride)
                put("updatedAtMs", b.updatedAtMs)
                put("isFrozen", b.isFrozen)
                if (b.frozenPlannedMinutes > 0) put("frozenPlannedMinutes", b.frozenPlannedMinutes)
                if (b.lastEffectiveMinutes != null) put("lastEffectiveMinutes", b.lastEffectiveMinutes)
                if (b.lastDiffMinutes != null) put("lastDiffMinutes", b.lastDiffMinutes)
                if (b.lastCreditedSickDays > 0) put("lastCreditedSickDays", b.lastCreditedSickDays)
                if (b.lastCreditedSickMinutes > 0) put("lastCreditedSickMinutes", b.lastCreditedSickMinutes)
            }
            val mArr = JSONArray()
            for (m in b.capturedMonths.sorted()) mArr.put(m)
            obj.put("capturedMonths", mArr)

            val dArr = JSONArray()
            for ((date, entry) in b.plannedDays.entries.sortedBy { it.key }) {
                dArr.put(
                    JSONObject().apply {
                        put("date", date.toString())
                        put("minutes", entry.minutes)
                        put("startText", entry.startText)
                        put("endText", entry.endText)
                    }
                )
            }
            obj.put("plannedDays", dArr)
            arr.put(obj)
        }
        return arr
    }

    private fun ensureLoadedLocked(context: Context) {
        if (loaded) return
        loaded = true
        try {
            val file = storageFile(context)
            if (!file.exists()) return
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val arr = root.optJSONArray("periods") ?: return
            baselines.clear()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val parsed = parseBaselineObject(obj, defaultUpdatedAtMs = 0L) ?: continue
                baselines[parsed.periodStart] = parsed
            }
        } catch (_: Exception) {
        }
    }
'''

PBM_PERSIST_EXPORT_IMPORT = r'''    private fun persistLocked(context: Context) {
        try {
            applyRetentionPoliciesLocked()
            val root = JSONObject().put("periods", serializeBaselinesLocked())
            ShiftDomainUtils.writeFileAtomically(storageFile(context), root.toString())
        } catch (_: Exception) {
        }
    }

    fun getBaseline(context: Context, periodStart: LocalDate): PeriodBaseline? {
        return synchronized(lock) {
            ensureLoadedLocked(context)
            baselines[periodStart]
        }
    }

    fun getPlannedDayBaseline(context: Context, periodStart: LocalDate, date: LocalDate): PlannedDayBaseline? {
        return getBaseline(context, periodStart)?.plannedDays?.get(date)
    }

    fun exportBaselinesJson(context: Context): JSONArray {
        return synchronized(lock) {
            ensureLoadedLocked(context)
            serializeBaselinesLocked()
        }
    }

    fun importBaselinesJson(context: Context, arr: JSONArray?): Int {
        if (arr == null || arr.length() == 0) return 0
        var imported = 0
        val nowMs = System.currentTimeMillis()
        synchronized(lock) {
            ensureLoadedLocked(context)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val parsed = parseBaselineObject(obj, defaultUpdatedAtMs = nowMs) ?: continue
                baselines[parsed.periodStart] = parsed
                imported++
            }
            if (imported > 0) {
                version++
                persistLocked(context)
            }
        }
        return imported
    }
'''


def patch_strings_xml(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    for name in UNUSED_STRINGS:
        pattern = re.compile(rf'^[ \t]*<string name="{re.escape(name)}"[^>]*>.*?</string>[ \t]*\n?', re.MULTILINE | re.DOTALL)
        text = pattern.sub("", text)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.relative_to(path.parents[3])}")
        return True
    print(f"  [OK - jo sovellettu] {path.relative_to(path.parents[3])}")
    return False


def patch_shift_domain_utils(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "fun shareFileViaProvider(" in text:
        print("  [OK - jo sovellettu] ShiftDomainUtils.kt")
        return False

    for imp in [
        "android.app.Activity",
        "android.content.Intent",
        "android.net.Uri",
        "androidx.core.content.FileProvider",
    ]:
        text = ensure_import(text, imp)

    anchor = "    fun writeFileAtomically(file: File, content: String) {"
    if anchor not in text:
        print("  [VIRHE] writeFileAtomically-ankkuria ei löytynyt: ShiftDomainUtils.kt")
        return False
    text = text.replace(anchor, SHIFT_DOMAIN_HELPERS + "\n" + anchor, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftDomainUtils.kt")
        return True
    return False


def patch_yearly_report_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "ShiftDomainUtils.shareFileViaProvider(" in text and "classifyShiftKind(" not in text:
        print("  [OK - jo sovellettu] YearlyReportHelper.kt")
        return False

    old_classify = """    private fun classifyShiftKind(shift: CalendarDisplayShift): String {
        return when {
            shift.startMinutes >= 20 * 60 || shift.endMinutes < shift.startMinutes -> "night"
            shift.startMinutes >= 12 * 60 -> "evening"
            else -> "morning"
        }
    }

    private fun shiftKindLabel(context: Context, kind: String): String {
        return when (kind) {
            "night" -> DemoModeHelper.str(context, R.string.yearly_type_night)
            "evening" -> DemoModeHelper.str(context, R.string.yearly_type_evening)
            else -> DemoModeHelper.str(context, R.string.yearly_type_morning)
        }
    }"""

    new_classify = """    private fun shiftKindLabel(context: Context, kind: ShiftDomainUtils.ShiftCategory): String {
        return when (kind) {
            ShiftDomainUtils.ShiftCategory.NIGHT -> DemoModeHelper.str(context, R.string.yearly_type_night)
            ShiftDomainUtils.ShiftCategory.EVENING -> DemoModeHelper.str(context, R.string.yearly_type_evening)
            ShiftDomainUtils.ShiftCategory.MORNING -> DemoModeHelper.str(context, R.string.yearly_type_morning)
        }
    }"""

    if old_classify in text:
        text = text.replace(old_classify, new_classify, 1)

    old_loop_cls = """                    val kind = classifyShiftKind(sh)
                    when (kind) {
                        "night" -> nightCount++
                        "evening" -> eveningCount++
                        else -> morningCount++
                    }"""
    new_loop_cls = """                    val kind = ShiftDomainUtils.classifyShift(sh)
                    when (kind) {
                        ShiftDomainUtils.ShiftCategory.NIGHT -> nightCount++
                        ShiftDomainUtils.ShiftCategory.EVENING -> eveningCount++
                        ShiftDomainUtils.ShiftCategory.MORNING -> morningCount++
                    }"""
    if old_loop_cls in text:
        text = text.replace(old_loop_cls, new_loop_cls, 1)

    old_csv_share = """            val appCtx = context.applicationContext
            val outDir = File(appCtx.cacheDir, "shared_schedules").apply { mkdirs() }
            val outFile = File(outDir, "vuosikooste-${report.year}.csv")
            outFile.writeText(sb.toString(), Charsets.UTF_8)
            shareFile(context, outFile, "text/csv")"""
    new_csv_share = """            val outDir = ShiftDomainUtils.sharedSchedulesDir(context)
            val outFile = File(outDir, "vuosikooste-${report.year}.csv")
            outFile.writeText(sb.toString(), Charsets.UTF_8)
            ShiftDomainUtils.shareFileViaProvider(context, outFile, "text/csv")"""
    if old_csv_share in text:
        text = text.replace(old_csv_share, new_csv_share, 1)

    old_pdf_share = """            val appCtx = context.applicationContext
            val outDir = File(appCtx.cacheDir, "shared_schedules").apply { mkdirs() }
            val outFile = File(outDir, "vuosikooste-${report.year}.pdf")
            FileOutputStream(outFile).use { fos -> pdf.writeTo(fos) }
            shareFile(context, outFile, "application/pdf")"""
    new_pdf_share = """            val outDir = ShiftDomainUtils.sharedSchedulesDir(context)
            val outFile = File(outDir, "vuosikooste-${report.year}.pdf")
            FileOutputStream(outFile).use { fos -> pdf.writeTo(fos) }
            ShiftDomainUtils.shareFileViaProvider(context, outFile, "application/pdf")"""
    if old_pdf_share in text:
        text = text.replace(old_pdf_share, new_pdf_share, 1)

    old_share_fn = """
    private fun shareFile(context: Context, file: File, mimeType: String) {
        val appCtx = context.applicationContext
        val uri = FileProvider.getUriForFile(appCtx, "${appCtx.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, file.name).apply {
            if (context !is android.app.Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        context.startActivity(chooser)
    }"""
    if old_share_fn in text:
        text = text.replace(old_share_fn, "", 1)

    text = remove_import(text, "android.content.Intent")
    text = remove_import(text, "androidx.core.content.FileProvider")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] YearlyReportHelper.kt")
        return True
    print("  [OK - jo sovellettu] YearlyReportHelper.kt")
    return False


def patch_settings_backup_manager(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "ShiftDomainUtils.shareFileViaProvider(" in text:
        print("  [OK - jo sovellettu] SettingsBackupManager.kt")
        return False

    old_export = """            val appCtx = context.applicationContext
            val json = buildBackupJson(appCtx)
            val outDir = File(appCtx.cacheDir, "shared_schedules").apply { mkdirs() }
            val dateStr = LocalDate.now().toString()
            val outFile = File(outDir, "numeron-vuorovahti-backup-$dateStr.json")
            outFile.writeText(json.toString(2), Charsets.UTF_8)

            val uri = FileProvider.getUriForFile(
                appCtx,
                "${appCtx.packageName}.fileprovider",
                outFile
            )
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, outFile.name)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(
                shareIntent,
                DemoModeHelper.str(context, R.string.backup_export_chooser_title)
            ).apply {
                if (context !is android.app.Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(chooser)"""

    new_export = """            val appCtx = context.applicationContext
            val json = buildBackupJson(appCtx)
            val outDir = ShiftDomainUtils.sharedSchedulesDir(appCtx)
            val dateStr = LocalDate.now().toString()
            val outFile = File(outDir, "numeron-vuorovahti-backup-$dateStr.json")
            outFile.writeText(json.toString(2), Charsets.UTF_8)
            ShiftDomainUtils.shareFileViaProvider(
                context = context,
                file = outFile,
                mimeType = "application/json",
                subject = outFile.name,
                chooserTitle = DemoModeHelper.str(context, R.string.backup_export_chooser_title)
            )"""

    if old_export in text:
        text = text.replace(old_export, new_export, 1)
    text = remove_import(text, "android.content.Intent")
    text = remove_import(text, "androidx.core.content.FileProvider")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsBackupManager.kt")
        return True
    print("  [OK - jo sovellettu] SettingsBackupManager.kt")
    return False


def patch_schedule_share_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "ShiftDomainUtils.shareFileViaProvider(" in text:
        print("  [OK - jo sovellettu] ScheduleShareHelper.kt")
        return False

    old_block = """        AppCoroutines.launchIo {
            val uri = try {
                val bitmap = renderScheduleBitmap(appCtx, title, startDate, endDate, dayMapSnapshot)
                val outDir = File(appCtx.cacheDir, "shared_schedules").apply { mkdirs() }
                val cutoffMs = System.currentTimeMillis() - SHARE_CACHE_MAX_AGE_MS
                outDir.listFiles()?.forEach { old ->
                    if (old.isFile && old.lastModified() < cutoffMs) {
                        old.delete()
                    }
                }
                val outFile = File(outDir, "vuorolista_${startDate}_${endDate}.png")
                try {
                    FileOutputStream(outFile).use { fos ->
                        bitmap.compress(Bitmap.CompressFormat.PNG, 95, fos)
                    }
                } finally {
                    bitmap.recycle()
                }
                FileProvider.getUriForFile(appCtx, "${appCtx.packageName}.fileprovider", outFile)
            } catch (_: Exception) {
                null
            }

            withContext(Dispatchers.Main) {
                try {
                    val hostAct = context as? Activity
                    if (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed)) {
                        return@withContext
                    }
                    if (uri == null) {
                        Toast.makeText(
                            hostAct ?: appCtx,
                            DemoModeHelper.str(context, R.string.ui_760751d4),
                            Toast.LENGTH_SHORT
                        ).show()
                        return@withContext
                    }
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "image/png"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_SUBJECT, title)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    val chooser = Intent.createChooser(
                        intent,
                        DemoModeHelper.str(context, R.string.ui_a3a98f2b)
                    ).apply {
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        if (hostAct == null) {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                    }
                    (hostAct ?: appCtx).startActivity(chooser)"""

    new_block = """        AppCoroutines.launchIo {
            val renderedFile = try {
                val bitmap = renderScheduleBitmap(appCtx, title, startDate, endDate, dayMapSnapshot)
                val outDir = ShiftDomainUtils.sharedSchedulesDir(appCtx)
                val cutoffMs = System.currentTimeMillis() - SHARE_CACHE_MAX_AGE_MS
                outDir.listFiles()?.forEach { old ->
                    if (old.isFile && old.lastModified() < cutoffMs) {
                        old.delete()
                    }
                }
                val outFile = File(outDir, "vuorolista_${startDate}_${endDate}.png")
                try {
                    FileOutputStream(outFile).use { fos ->
                        bitmap.compress(Bitmap.CompressFormat.PNG, 95, fos)
                    }
                } finally {
                    bitmap.recycle()
                }
                outFile
            } catch (_: Exception) {
                null
            }

            withContext(Dispatchers.Main) {
                try {
                    val hostAct = context as? Activity
                    if (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed)) {
                        return@withContext
                    }
                    if (renderedFile == null) {
                        Toast.makeText(
                            hostAct ?: appCtx,
                            DemoModeHelper.str(context, R.string.ui_760751d4),
                            Toast.LENGTH_SHORT
                        ).show()
                        return@withContext
                    }
                    ShiftDomainUtils.shareFileViaProvider(
                        context = hostAct ?: appCtx,
                        file = renderedFile,
                        mimeType = "image/png",
                        subject = title,
                        chooserTitle = DemoModeHelper.str(context, R.string.ui_a3a98f2b)
                    )"""

    if old_block in text:
        text = text.replace(old_block, new_block, 1)
    text = remove_import(text, "androidx.core.content.FileProvider")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ScheduleShareHelper.kt")
        return True
    print("  [OK - jo sovellettu] ScheduleShareHelper.kt")
    return False


def patch_period_balance_manager(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "private fun serializeBaselinesLocked(): JSONArray" in text:
        print("  [OK - jo sovellettu] PeriodBalanceManager.kt")
        return False

    s1 = text.find("    private fun ensureLoadedLocked(context: Context) {")
    e1 = text.find("    private fun applyRetentionPoliciesLocked(): Boolean {")
    if s1 < 0 or e1 <= s1:
        print("  [VIRHE] ensureLoadedLocked-ankkuria ei löytynyt: PeriodBalanceManager.kt")
        return False
    text = text[:s1] + PBM_PARSE_AND_SERIALIZE + "\n" + text[e1:]

    s2 = text.find("    private fun persistLocked(context: Context) {")
    e2 = text.find("    private fun shiftDurationMinutes(date: LocalDate, shift: CalendarDisplayShift): Int =")
    if s2 < 0 or e2 <= s2:
        print("  [VIRHE] persistLocked-ankkuria ei löytynyt: PeriodBalanceManager.kt")
        return False
    text = text[:s2] + PBM_PERSIST_EXPORT_IMPORT + "\n" + text[e2:]

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] PeriodBalanceManager.kt")
        return True
    return False


def patch_day_notes_manager(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "private fun buildNotesJsonLocked(): JSONObject" in text:
        print("  [OK - jo sovellettu] DayNotesManager.kt")
        return False

    old_persist = """    private fun persistLocked(context: Context, demo: Boolean) {
        try {
            val root = JSONObject()
            for ((date, text) in notes.entries.sortedBy { it.key }) {
                if (text.isNotBlank()) {
                    root.put(date.toString(), text.trim())
                }
            }
            ShiftDomainUtils.writeFileAtomically(storageFile(context, demo), root.toString())
        } catch (_: Exception) {
        }
    }

    private fun persistCompLocked(context: Context, demo: Boolean) {
        try {
            val root = JSONObject()
            for ((date, comp) in compensations.entries.sortedBy { it.key }) {
                if (comp.amountEuros > 0.0 && comp.amountEuros.isFinite()) {
                    root.put(
                        date.toString(),
                        JSONObject().apply {
                            put("amount", comp.amountEuros)
                            put("label", comp.label.trim())
                        }
                    )
                }
            }
            ShiftDomainUtils.writeFileAtomically(compStorageFile(context, demo), root.toString())
        } catch (_: Exception) {
        }
    }"""

    new_persist = """    private fun buildNotesJsonLocked(): JSONObject {
        val root = JSONObject()
        for ((date, text) in notes.entries.sortedBy { it.key }) {
            val trimmed = text.trim()
            if (trimmed.isNotEmpty()) {
                root.put(date.toString(), trimmed)
            }
        }
        return root
    }

    private fun buildCompensationsJsonLocked(): JSONObject {
        val root = JSONObject()
        for ((date, comp) in compensations.entries.sortedBy { it.key }) {
            if (comp.amountEuros > 0.0 && comp.amountEuros.isFinite()) {
                root.put(
                    date.toString(),
                    JSONObject().apply {
                        put("amount", comp.amountEuros)
                        put("label", comp.label.trim())
                    }
                )
            }
        }
        return root
    }

    private fun persistLocked(context: Context, demo: Boolean) {
        try {
            ShiftDomainUtils.writeFileAtomically(storageFile(context, demo), buildNotesJsonLocked().toString())
        } catch (_: Exception) {
        }
    }

    private fun persistCompLocked(context: Context, demo: Boolean) {
        try {
            ShiftDomainUtils.writeFileAtomically(compStorageFile(context, demo), buildCompensationsJsonLocked().toString())
        } catch (_: Exception) {
        }
    }"""

    if old_persist in text:
        text = text.replace(old_persist, new_persist, 1)

    old_exp_notes = """    fun exportNotesJson(context: Context): JSONObject {
        val demo = isDemo(context)
        return synchronized(lock) {
            ensureLoadedLocked(context, demo)
            val obj = JSONObject()
            for ((date, text) in notes.entries.sortedBy { it.key }) {
                if (text.isNotBlank()) {
                    obj.put(date.toString(), text)
                }
            }
            obj
        }
    }"""
    new_exp_notes = """    fun exportNotesJson(context: Context): JSONObject {
        val demo = isDemo(context)
        return synchronized(lock) {
            ensureLoadedLocked(context, demo)
            buildNotesJsonLocked()
        }
    }"""
    if old_exp_notes in text:
        text = text.replace(old_exp_notes, new_exp_notes, 1)

    old_exp_comp = """    fun exportCompensationsJson(context: Context): JSONObject {
        val demo = isDemo(context)
        return synchronized(lock) {
            ensureCompLoadedLocked(context, demo)
            val obj = JSONObject()
            for ((date, comp) in compensations.entries.sortedBy { it.key }) {
                if (comp.amountEuros > 0.0 && comp.amountEuros.isFinite()) {
                    obj.put(
                        date.toString(),
                        JSONObject().apply {
                            put("amount", comp.amountEuros)
                            put("label", comp.label)
                        }
                    )
                }
            }
            obj
        }
    }"""
    new_exp_comp = """    fun exportCompensationsJson(context: Context): JSONObject {
        val demo = isDemo(context)
        return synchronized(lock) {
            ensureCompLoadedLocked(context, demo)
            buildCompensationsJsonLocked()
        }
    }"""
    if old_exp_comp in text:
        text = text.replace(old_exp_comp, new_exp_comp, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] DayNotesManager.kt")
        return True
    print("  [OK - jo sovellettu] DayNotesManager.kt")
    return False


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "enum class ShiftKind" not in text:
        print("  [OK - jo sovellettu] NativeShiftsView.kt")
        return False

    text = text.replace("    internal enum class ShiftKind { MORNING, EVENING, NIGHT }\n\n", "", 1)
    old_cls = """    internal fun classifyShift(shift: CalendarDisplayShift): ShiftKind = when (ShiftDomainUtils.classifyShift(shift)) {
        ShiftDomainUtils.ShiftCategory.NIGHT -> ShiftKind.NIGHT
        ShiftDomainUtils.ShiftCategory.EVENING -> ShiftKind.EVENING
        ShiftDomainUtils.ShiftCategory.MORNING -> ShiftKind.MORNING
    }"""
    new_cls = """    internal fun classifyShift(shift: CalendarDisplayShift): ShiftDomainUtils.ShiftCategory =
        ShiftDomainUtils.classifyShift(shift)"""
    if old_cls in text:
        text = text.replace(old_cls, new_cls, 1)

    text = text.replace("ShiftKind.NIGHT", "ShiftDomainUtils.ShiftCategory.NIGHT")
    text = text.replace("ShiftKind.EVENING", "ShiftDomainUtils.ShiftCategory.EVENING")
    text = text.replace("ShiftKind.MORNING", "ShiftDomainUtils.ShiftCategory.MORNING")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsView.kt")
        return True
    return False


def patch_native_shifts_grid_renderer(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "import fi.numeron.vuorovahti.NativeShiftsView.ShiftKind" not in text and "private fun isOvernightShift(" not in text:
        print("  [OK - jo sovellettu] NativeShiftsGridRenderer.kt")
        return False

    text = remove_import(text, "fi.numeron.vuorovahti.NativeShiftsView.ShiftKind")
    text = text.replace("ShiftKind.NIGHT", "ShiftDomainUtils.ShiftCategory.NIGHT")
    text = text.replace("ShiftKind.EVENING", "ShiftDomainUtils.ShiftCategory.EVENING")
    text = text.replace("ShiftKind.MORNING", "ShiftDomainUtils.ShiftCategory.MORNING")

    old_overnight = """private fun isOvernightShift(shift: CalendarDisplayShift): Boolean =
    shift.endMinutes in 1 until shift.startMinutes

"""
    if old_overnight in text:
        text = text.replace(old_overnight, "", 1)
    text = text.replace("isOvernightShift(", "ShiftDomainUtils.isOvernightShift(")
    text = text.replace("ShiftDomainUtils.ShiftDomainUtils.isOvernightShift(", "ShiftDomainUtils.isOvernightShift(")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsGridRenderer.kt")
        return True
    return False


def patch_week_list_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "fun formatShiftLocationWithTag(" in text and "ShiftDomainUtils.parsePositiveDecimal(" in text:
        print("  [OK - jo sovellettu] NativeShiftsWeekListSheet.kt")
        return False

    old_parse = 'val parsed = amountEdit.text?.toString().orEmpty().trim().replace(" ", "").replace(",", ".").toDoubleOrNull()\n                        if (parsed == null || parsed <= 0.0) {'
    new_parse = 'val parsed = ShiftDomainUtils.parsePositiveDecimal(amountEdit.text?.toString())\n                        if (parsed == null) {'
    if old_parse in text:
        text = text.replace(old_parse, new_parse, 1)

    old_night_and_loc = """            val prevDayDate = entry.date.minusDays(1)
            val prevDayShifts = entryShiftsByDate[prevDayDate] ?: combinedMap[prevDayDate]?.shifts.orEmpty()
            val incomingOvernightShifts = prevDayShifts.filter { it.endMinutes in 1 until it.startMinutes }
            for (prevSh in incomingOvernightShifts) {
                dayHasContent = true
                val bgRgb = pickShiftRgb(prevSh, morningRgb, eveningRgb, nightRgb)
                val fgCol = UiStyleHelper.shiftBadgeTextColor(context, bgRgb, tintedOverride = true)
                val isOtherLocList = highlightOther && isOtherLocationShift(prevSh, homeUnit)
                val locRawClean = prevSh.location.replace(NativeShiftsView.LEADING_NUMS_REGEX, "").trim()
                val locClean = ShiftDomainUtils.formatDisplayLocation(context, locRawClean, homeUnit)
                val locWithTag = if (isOtherLocList) {
                    val tag = DemoModeHelper.str(context, R.string.ui_d38cd966)
                    if (locClean.isNotEmpty()) "$locClean ($tag)" else tag
                } else {
                    locClean
                }
                val endLabel = DemoModeHelper.str(
                    context,
                    R.string.night_shift_ends_morning,
                    prevSh.endText,
                    prevSh.startText
                )
                val detailLine = listOf(
                    (if (isOtherLocList) "↗ ↳ " else "↳ ") + endLabel,
                    locWithTag
                ).filter { it.isNotBlank() }.joinToString(" • ")

                dayCard.addView(
                    TextView(context).apply {
                        text = detailLine
                        setTextColor(fgCol)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.shiftBadgeDrawable(context, bgRgb, 8f, tintedOverride = true)
                        setPadding(dp(10), dp(5), dp(10), dp(5))
                        alpha = 0.88f
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                )
            }

            for (sh in entry.shifts) {
                dayHasContent = true
                val bgRgb = pickShiftRgb(sh, morningRgb, eveningRgb, nightRgb)
                val fgCol = UiStyleHelper.shiftBadgeTextColor(context, bgRgb)
                val isOtherLocList = highlightOther && isOtherLocationShift(sh, homeUnit)
                val locRawClean = sh.location.replace(NativeShiftsView.LEADING_NUMS_REGEX, "").trim()
                val locClean = ShiftDomainUtils.formatDisplayLocation(context, locRawClean, homeUnit)
                val locWithTag = if (isOtherLocList) {
                    val tag = DemoModeHelper.str(context, R.string.ui_d38cd966)
                    if (locClean.isNotEmpty()) "$locClean ($tag)" else tag
                } else {
                    locClean
                }"""

    new_night_and_loc = """            fun formatShiftLocationWithTag(rawLocation: String, isOtherLoc: Boolean): String {
                val locRawClean = rawLocation.replace(NativeShiftsView.LEADING_NUMS_REGEX, "").trim()
                val locClean = ShiftDomainUtils.formatDisplayLocation(context, locRawClean, homeUnit)
                return if (isOtherLoc) {
                    val tag = DemoModeHelper.str(context, R.string.ui_d38cd966)
                    if (locClean.isNotEmpty()) "$locClean ($tag)" else tag
                } else {
                    locClean
                }
            }

            val prevDayDate = entry.date.minusDays(1)
            val prevDayShifts = entryShiftsByDate[prevDayDate] ?: combinedMap[prevDayDate]?.shifts.orEmpty()
            val incomingOvernightShifts = prevDayShifts.filter { ShiftDomainUtils.isOvernightShift(it) }
            for (prevSh in incomingOvernightShifts) {
                dayHasContent = true
                val bgRgb = pickShiftRgb(prevSh, morningRgb, eveningRgb, nightRgb)
                val fgCol = UiStyleHelper.shiftBadgeTextColor(context, bgRgb, tintedOverride = true)
                val isOtherLocList = highlightOther && isOtherLocationShift(prevSh, homeUnit)
                val locWithTag = formatShiftLocationWithTag(prevSh.location, isOtherLocList)
                val endLabel = DemoModeHelper.str(
                    context,
                    R.string.night_shift_ends_morning,
                    prevSh.endText,
                    prevSh.startText
                )
                val detailLine = listOf(
                    (if (isOtherLocList) "↗ ↳ " else "↳ ") + endLabel,
                    locWithTag
                ).filter { it.isNotBlank() }.joinToString(" • ")

                dayCard.addView(
                    TextView(context).apply {
                        text = detailLine
                        setTextColor(fgCol)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.shiftBadgeDrawable(context, bgRgb, 8f, tintedOverride = true)
                        setPadding(dp(10), dp(5), dp(10), dp(5))
                        alpha = 0.88f
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                )
            }

            for (sh in entry.shifts) {
                dayHasContent = true
                val bgRgb = pickShiftRgb(sh, morningRgb, eveningRgb, nightRgb)
                val fgCol = UiStyleHelper.shiftBadgeTextColor(context, bgRgb)
                val isOtherLocList = highlightOther && isOtherLocationShift(sh, homeUnit)
                val locWithTag = formatShiftLocationWithTag(sh.location, isOtherLocList)"""

    if old_night_and_loc in text:
        text = text.replace(old_night_and_loc, new_night_and_loc, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsWeekListSheet.kt")
        return True
    print("  [OK - jo sovellettu] NativeShiftsWeekListSheet.kt")
    return False


def patch_summary_cards_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "ShiftDomainUtils.parsePositiveDecimal(" in text:
        print("  [OK - jo sovellettu] ShiftSummaryCardsHelper.kt")
        return False

    old_parse = 'val parsed = editAmount.text?.toString().orEmpty().trim().replace(" ", "").replace(",", ".").toDoubleOrNull()\n                if (parsed == null || parsed <= 0.0) {'
    new_parse = 'val parsed = ShiftDomainUtils.parsePositiveDecimal(editAmount.text?.toString())\n                if (parsed == null) {'
    if old_parse in text:
        text = text.replace(old_parse, new_parse, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftSummaryCardsHelper.kt")
        return True
    print("  [OK - jo sovellettu] ShiftSummaryCardsHelper.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    changed = 0

    for rel in [
        "app/src/main/res/values/strings.xml",
        "app/src/main/res/values-fi/strings.xml",
    ]:
        p = root / rel
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings_xml(p):
            changed += 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    tasks = [
        ("ShiftDomainUtils.kt", patch_shift_domain_utils),
        ("YearlyReportHelper.kt", patch_yearly_report_helper),
        ("SettingsBackupManager.kt", patch_settings_backup_manager),
        ("ScheduleShareHelper.kt", patch_schedule_share_helper),
        ("PeriodBalanceManager.kt", patch_period_balance_manager),
        ("DayNotesManager.kt", patch_day_notes_manager),
        ("NativeShiftsView.kt", patch_native_shifts_view),
        ("NativeShiftsGridRenderer.kt", patch_native_shifts_grid_renderer),
        ("NativeShiftsWeekListSheet.kt", patch_week_list_sheet),
        ("ShiftSummaryCardsHelper.kt", patch_summary_cards_helper),
    ]
    for fname, fn in tasks:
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
