#!/usr/bin/env python3
# Numeron Vuorovahti - Toivetiedotteiden tiivis otsikkomuotoilu leimaussivulle (patch.py)
#
# 1. ShiftDomainUtils.kt:
#    - Lisää formatCompactRequestBulletinHeadline(item, en): parsii toivetiedotteen
#      (esim. "Jakson 2/2027 (18.1.-7.2.2027) työvuorotoiveet tulee jättää 20.12.2026 mennessä.")
#      muotoon "Toiveet jaksolle 2/2027 20.12. mennessä" (EN: "Requests for period 2/2027 by 20.12.")
#    - Muut kuin toivetiedotteet palauttavat null (alkuperäinen otsikko säilyy ennallaan)
# 2. NativeStampView.kt:
#    - renderBulletinsCard() näyttää tiiviin toiveotsikon leimaussivun Tiedotteet-kortissa
#      ja näyttää meta-rivillä jakson aikavälin (esim. "18.1.–7.2.2027 • Napauta lukeaksesi")
#      mikäli aikaväli löytyy tiedotteesta; avatussa lukukortissa näkyy yhä koko alkuperäinen tiedote
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import sys
from pathlib import Path


def find_pkg_dir() -> Path | None:
    for c in [
        Path("app/src/main/java/fi/numeron/vuorovahti"),
        Path("src/main/java/fi/numeron/vuorovahti"),
    ]:
        if c.exists() and c.is_dir():
            return c
    for p in Path(".").rglob("MainActivity.kt"):
        if ".git" not in p.parts and "build" not in p.parts:
            return p.parent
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


# 1. ShiftDomainUtils.kt
def patch_shift_domain_utils(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_fmt = '    val FMT_DATE_SINGLE: DateTimeFormatter = DateTimeFormatter.ofPattern("d.M.yyyy")'
    new_fmt = (
        '    val FMT_DATE_SINGLE: DateTimeFormatter = DateTimeFormatter.ofPattern("d.M.yyyy")\n'
        '    private val FMT_DAY_MONTH_PADDED: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.")'
    )
    if "FMT_DAY_MONTH_PADDED" not in text and old_fmt in text:
        text = text.replace(old_fmt, new_fmt, 1)

    old_anchor = """        return PeriodRequestDeadline(
            periodStart = periodStart,
            periodEnd = periodEnd,
            deadlineDate = deadlineDate,
            periodLabel = periodLabel
        )
    }"""

    new_fn = old_anchor + """

    fun formatCompactRequestBulletinHeadline(item: BulletinItem, en: Boolean): String? {
        val dl = parseRequestDeadlineFromBulletin(item)
        if (dl != null && dl.periodLabel.isNotBlank()) {
            val ddmm = dl.deadlineDate.format(FMT_DAY_MONTH_PADDED)
            return if (en) {
                "Requests for period ${dl.periodLabel} by $ddmm"
            } else {
                "Toiveet jaksolle ${dl.periodLabel} $ddmm mennessä"
            }
        }

        // Varapolku: tiedotteessa on toive-maininta, jaksonumero ja jättöpäivä, mutta ei suluissa olevaa aikaväliä
        val plainBody = item.htmlBody
            .replace("&nbsp;", " ", ignoreCase = true)
            .replace("&ndash;", "-", ignoreCase = true)
            .replace("&mdash;", "-", ignoreCase = true)
            .replace(HTML_TAG_REGEX, " ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
        val combined = "${item.title} $plainBody".trim()
        val lower = combined.lowercase()
        if (!lower.contains("toive") && !lower.contains("request")) return null

        val periodLabel = BULLETIN_PERIOD_LABEL_REGEX.find(combined)?.groupValues?.getOrNull(1).orEmpty()
        if (periodLabel.isBlank()) return null

        val rangeMatch = BULLETIN_RANGE_REGEX.find(combined)
        val searchText = if (rangeMatch != null) {
            combined.substring(0, rangeMatch.range.first) + " " + combined.substring(rangeMatch.range.last + 1)
        } else {
            combined
        }
        val dlMatch = BULLETIN_DEADLINE_BEFORE_REGEX.find(searchText)
            ?: BULLETIN_DEADLINE_AFTER_REGEX.find(searchText)
            ?: return null
        val dDay = dlMatch.groupValues[1].toIntOrNull() ?: return null
        val dMonth = dlMatch.groupValues[2].toIntOrNull() ?: return null
        if (dDay !in 1..31 || dMonth !in 1..12) return null

        val ddmm = "${dDay.toString().padStart(2, '0')}.${dMonth.toString().padStart(2, '0')}."
        return if (en) {
            "Requests for period $periodLabel by $ddmm"
        } else {
            "Toiveet jaksolle $periodLabel $ddmm mennessä"
        }
    }"""

    if "fun formatCompactRequestBulletinHeadline(" not in text and old_anchor in text:
        text = text.replace(old_anchor, new_fn, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftDomainUtils.kt: lisätty formatCompactRequestBulletinHeadline()")
        return True
    print("  [OK - jo sovellettu] ShiftDomainUtils.kt")
    return False


# 2. NativeStampView.kt
def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_render = """        txtBulletinLatestTitle.text = latest.title.ifBlank { DemoModeHelper.str(context, R.string.ui_37bb6ee3) }
        val tapHint = DemoModeHelper.str(context, R.string.ui_62d564a9)
        txtBulletinLatestMeta.text = if (latest.dateText.isNotBlank()) {
            "${latest.dateText}  •  $tapHint"
        } else {
            tapHint
        }"""

    new_render = """        val compactRequestHeadline = ShiftDomainUtils.formatCompactRequestBulletinHeadline(latest, en)
        txtBulletinLatestTitle.text = compactRequestHeadline
            ?: latest.title.ifBlank { DemoModeHelper.str(context, R.string.ui_37bb6ee3) }
        val parsedDeadline = if (compactRequestHeadline != null) {
            ShiftDomainUtils.parseRequestDeadlineFromBulletin(latest)
        } else {
            null
        }
        val tapHint = DemoModeHelper.str(context, R.string.ui_62d564a9)
        val metaLead = if (parsedDeadline != null) {
            val startFmt = if (parsedDeadline.periodStart.year == parsedDeadline.periodEnd.year) {
                parsedDeadline.periodStart.format(ShiftDomainUtils.FMT_SHORT_DATE)
            } else {
                parsedDeadline.periodStart.format(ShiftDomainUtils.FMT_DATE_SINGLE)
            }
            val endFmt = parsedDeadline.periodEnd.format(ShiftDomainUtils.FMT_DATE_SINGLE)
            "$startFmt–$endFmt"
        } else {
            latest.dateText
        }
        txtBulletinLatestMeta.text = if (metaLead.isNotBlank()) {
            "$metaLead  •  $tapHint"
        } else {
            tapHint
        }"""

    if "val compactRequestHeadline =" not in text and old_render in text:
        text = text.replace(old_render, new_render, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt: tiivis toivetiedoteotsikko & jakson aikaväli leimaussivulle")
        return True
    print("  [OK - jo sovellettu] NativeStampView.kt")
    return False


def main() -> int:
    pkg = find_pkg_dir()
    if pkg is None:
        print("[VIRHE] Paketinhakemistoa fi/numeron/vuorovahti ei löytynyt.")
        return 1

    changed = 0
    for fname, fn in [
        ("ShiftDomainUtils.kt", patch_shift_domain_utils),
        ("NativeStampView.kt", patch_native_stamp_view),
    ]:
        p = pkg / fname
        if p.exists():
            print(f"Käsitellään: {p}")
            if fn(p):
                changed += 1
        else:
            print(f"  [VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
