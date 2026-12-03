#!/usr/bin/env python3
# Numeron Vuorovahti – Idempotentti patch.py:
# - Häivyttää "Lisää toive" -napin (ja estolistan kohdat) menneelle, meneillään olevalle ja seuraavalle listalle
# - Näyttää tapauskohtaisen lyhyen Toast-viestin painettaessa (mennyt / meneillään oleva / seuraava lista)
# - Estää uuden toiveen tallennuksen myös lomakkeelta, jos päivämäärä on estetyllä listalla
# - Korottaa versionCode +1 ja versionName +1 tiedostossa app/build.gradle.kts vain, jos muutoksia syntyi

import re
import sys
from pathlib import Path

NS_HELPER = '    private fun getNewRequestBlockReason(targetDate: LocalDate, en: Boolean): String? {\n        val prefs = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)\n        val rawAnchor = prefs.getString("shift_period_anchor_iso", "2026-12-28").orEmpty().trim()\n        val parsedAnchor = try {\n            LocalDate.parse(rawAnchor)\n        } catch (_: Exception) {\n            LocalDate.of(2026, 12, 28)\n        }\n        val anchorMonday = parsedAnchor.with(DayOfWeek.MONDAY)\n        val targetMonday = targetDate.with(DayOfWeek.MONDAY)\n        val todayMonday = LocalDate.now().with(DayOfWeek.MONDAY)\n        val targetIdx = Math.floorDiv(ChronoUnit.DAYS.between(anchorMonday, targetMonday), PERIOD_DAYS)\n        val currentIdx = Math.floorDiv(ChronoUnit.DAYS.between(anchorMonday, todayMonday), PERIOD_DAYS)\n        return when {\n            targetIdx < currentIdx -> if (en) {\n                "You cannot submit requests for a past list"\n            } else {\n                "Et voi esittää toiveita menneelle listalle"\n            }\n            targetIdx == currentIdx -> if (en) {\n                "You cannot submit requests for the current list"\n            } else {\n                "Et voi esittää toiveita meneillään olevalle listalle"\n            }\n            targetIdx == currentIdx + 1L -> if (en) {\n                "You cannot submit requests for the next list"\n            } else {\n                "Et voi esittää toiveita seuraavalle listalle"\n            }\n            else -> null\n        }\n    }\n\n    private fun showDayDetailsDialog('
NS_TARGET = '            val btnAddReq = Button(context).apply {\n                text = if (en) "Add Request" else "Lisää toive"\n                isAllCaps = false\n                setTextColor(Color.WHITE)\n                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)\n                setTypeface(null, Typeface.BOLD)\n                background = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)\n                compoundDrawablePadding = dp(5)\n                setCompoundDrawables(\n                    UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_plus, "#FFFFFF", 15),\n                    null,\n                    null,\n                    null\n                )\n                UiStyleHelper.attachPressScale(this)\n                setOnClickListener {\n                    dialog.dismiss()\n                    if (baseUrl.isNotBlank()) {\n                        onOpenRequestSheet(\n                            date,\n                            null,\n                            if (en) "New request ($dateStr)" else "Uusi toive ($dateStr)"\n                        )\n                    }\n                }\n            }\n'
NS_REPLACEMENT = '            val requestBlockReason = getNewRequestBlockReason(date, en)\n            val isRequestDayAllowed = (requestBlockReason == null)\n            val btnAddReq = Button(context).apply {\n                text = if (en) "Add Request" else "Lisää toive"\n                isAllCaps = false\n                setTextColor(Color.WHITE)\n                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)\n                setTypeface(null, Typeface.BOLD)\n                background = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)\n                compoundDrawablePadding = dp(5)\n                setCompoundDrawables(\n                    UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_plus, "#FFFFFF", 15),\n                    null,\n                    null,\n                    null\n                )\n                alpha = if (isRequestDayAllowed) 1f else 0.38f\n                if (isRequestDayAllowed) {\n                    UiStyleHelper.attachPressScale(this)\n                }\n                setOnClickListener {\n                    if (!isRequestDayAllowed) {\n                        Toast.makeText(context, requestBlockReason, Toast.LENGTH_SHORT).show()\n                        return@setOnClickListener\n                    }\n                    dialog.dismiss()\n                    if (baseUrl.isNotBlank()) {\n                        onOpenRequestSheet(\n                            date,\n                            null,\n                            if (en) "New request ($dateStr)" else "Uusi toive ($dateStr)"\n                        )\n                    }\n                }\n            }\n'
NS_OTHER_TARGET = '                                    setOnClickListener {\n                                        UiStyleHelper.performTickHaptic(it)\n                                        dialog.dismiss()\n                                        onOpenRequestSheet(date, oReq.requestTypeId, oReq.typeName)\n                                    }'
NS_OTHER_REPLACEMENT = '                                    if (!isRequestDayAllowed) {\n                                        row.alpha = 0.38f\n                                    }\n                                    setOnClickListener {\n                                        if (!isRequestDayAllowed) {\n                                            Toast.makeText(context, requestBlockReason, Toast.LENGTH_SHORT).show()\n                                            return@setOnClickListener\n                                        }\n                                        UiStyleHelper.performTickHaptic(it)\n                                        dialog.dismiss()\n                                        onOpenRequestSheet(date, oReq.requestTypeId, oReq.typeName)\n                                    }'
NR_HELPER = '    private fun getNewRequestBlockReason(targetDate: LocalDate, en: Boolean): String? {\n        val periodDays = 21L\n        val prefs = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)\n        val rawAnchor = prefs.getString("shift_period_anchor_iso", "2026-12-28").orEmpty().trim()\n        val parsedAnchor = try {\n            LocalDate.parse(rawAnchor)\n        } catch (_: Exception) {\n            LocalDate.of(2026, 12, 28)\n        }\n        val anchorMonday = parsedAnchor.with(java.time.DayOfWeek.MONDAY)\n        val targetMonday = targetDate.with(java.time.DayOfWeek.MONDAY)\n        val todayMonday = LocalDate.now().with(java.time.DayOfWeek.MONDAY)\n        val targetIdx = Math.floorDiv(ChronoUnit.DAYS.between(anchorMonday, targetMonday), periodDays)\n        val currentIdx = Math.floorDiv(ChronoUnit.DAYS.between(anchorMonday, todayMonday), periodDays)\n        return when {\n            targetIdx < currentIdx -> if (en) {\n                "You cannot submit requests for a past list"\n            } else {\n                "Et voi esittää toiveita menneelle listalle"\n            }\n            targetIdx == currentIdx -> if (en) {\n                "You cannot submit requests for the current list"\n            } else {\n                "Et voi esittää toiveita meneillään olevalle listalle"\n            }\n            targetIdx == currentIdx + 1L -> if (en) {\n                "You cannot submit requests for the next list"\n            } else {\n                "Et voi esittää toiveita seuraavalle listalle"\n            }\n            else -> null\n        }\n    }\n\n    fun openRequestFormSheet('
NR_SAVE_TARGET = '            btnSave.setOnClickListener {'
NR_SAVE_REPLACEMENT = '            btnSave.setOnClickListener {\n                if (!isEdit) {\n                    val blockMsg = getNewRequestBlockReason(dateFrom, en)\n                    if (blockMsg != null) {\n                        Toast.makeText(context, blockMsg, Toast.LENGTH_SHORT).show()\n                        return@setOnClickListener\n                    }\n                }'


def find_file(filename: str) -> Path | None:
    candidates = [
        Path("app/src/main/java/fi/numeron/vuorovahti") / filename,
        Path("src/main/java/fi/numeron/vuorovahti") / filename,
        Path("app") / filename,
        Path(filename),
    ]
    for c in candidates:
        if c.exists():
            return c
    for p in Path(".").rglob(filename):
        if ".git" not in p.parts and "build" not in p.parts:
            return p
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


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "private fun getNewRequestBlockReason(" not in text and "    private fun showDayDetailsDialog(" in text:
        text = text.replace("    private fun showDayDetailsDialog(", NS_HELPER, 1)
        print("  [PÄIVITETTY] NativeShiftsView: lisätty getNewRequestBlockReason")

    if "val requestBlockReason = getNewRequestBlockReason(date, en)" not in text and NS_TARGET in text:
        text = text.replace(NS_TARGET, NS_REPLACEMENT, 1)
        print("  [PÄIVITETTY] NativeShiftsView: häivytetty Lisää toive -nappi ja lisätty tapauskohtainen Toast")

    if "if (!isRequestDayAllowed)" not in text and NS_OTHER_TARGET in text:
        text = text.replace(NS_OTHER_TARGET, NS_OTHER_REPLACEMENT, 1)
        print("  [PÄIVITETTY] NativeShiftsView: lisätty esto myös muiden toiveiden riville")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_native_requests_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "private fun getNewRequestBlockReason(" not in text and "    fun openRequestFormSheet(" in text:
        text = text.replace("    fun openRequestFormSheet(", NR_HELPER, 1)
        print("  [PÄIVITETTY] NativeRequestsView: lisätty getNewRequestBlockReason")

    if "getNewRequestBlockReason(dateFrom, en)" not in text and NR_SAVE_TARGET in text:
        text = text.replace(NR_SAVE_TARGET, NR_SAVE_REPLACEMENT, 1)
        print("  [PÄIVITETTY] NativeRequestsView: varmistettu esto myös lomakkeen tallennuksessa")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_build_gradle(path: Path, should_bump: bool) -> bool:
    if not should_bump:
        print("  [OK] Ei muutoksia, versiota ei koroteta")
        return False
    text, nl = read_text_keep_nl(path)
    orig = text
    m_code = re.search(r"versionCode\s*=\s*(\d+)", text)
    if m_code:
        old_v = int(m_code.group(1))
        next_v = old_v + 1
        text = text[:m_code.start()] + f"versionCode = {next_v}" + text[m_code.end():]
        print(f"  [PÄIVITETTY] versionCode {old_v} -> {next_v}")
    m_name = re.search(r'versionName\s*=\s*"(\d+)\.(\d+)\.(\d+)"', text)
    if m_name:
        maj, minor, patch_n = int(m_name.group(1)), int(m_name.group(2)), int(m_name.group(3))
        next_p = patch_n + 1
        text = text[:m_name.start()] + f'versionName = "{maj}.{minor}.{next_p}"' + text[m_name.end():]
        print(f'  [PÄIVITETTY] versionName "{maj}.{minor}.{patch_n}" -> "{maj}.{minor}.{next_p}"')
    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def main() -> int:
    changed = 0

    ns_p = find_file("NativeShiftsView.kt")
    if ns_p is not None:
        print(f"Käsitellään: {ns_p}")
        if patch_native_shifts_view(ns_p):
            changed += 1

    nr_p = find_file("NativeRequestsView.kt")
    if nr_p is not None:
        print(f"Käsitellään: {nr_p}")
        if patch_native_requests_view(nr_p):
            changed += 1

    gr_p = find_file("build.gradle.kts")
    if gr_p is not None:
        print(f"Käsitellään: {gr_p}")
        if patch_build_gradle(gr_p, should_bump=(changed > 0)):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
