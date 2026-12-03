#!/usr/bin/env python3
# Numeron Vuorovahti – Idempotentti patch.py:
# - Lisää viikkoluettelon jokaiselle toiveille sallitulle päivälle hillityn "+ Toive" / "+ Request" -painikkeen
# - Korottaa versionCode +1 ja versionName +1 tiedostossa app/build.gradle.kts vain, jos muutoksia syntyi

import re
import sys
from pathlib import Path

NS_HELPER_BLOCK = '    private fun isNewRequestBlockedForPeriod(targetDate: LocalDate): Boolean {\n        val prefs = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)\n        val rawAnchor = prefs.getString("shift_period_anchor_iso", "2026-12-28").orEmpty().trim()\n        val parsedAnchor = try {\n            LocalDate.parse(rawAnchor)\n        } catch (_: Exception) {\n            LocalDate.of(2026, 12, 28)\n        }\n        val anchorMonday = parsedAnchor.with(DayOfWeek.MONDAY)\n        val targetMonday = targetDate.with(DayOfWeek.MONDAY)\n        val todayMonday = LocalDate.now().with(DayOfWeek.MONDAY)\n        val targetIdx = Math.floorDiv(ChronoUnit.DAYS.between(anchorMonday, targetMonday), PERIOD_DAYS)\n        val currentIdx = Math.floorDiv(ChronoUnit.DAYS.between(anchorMonday, todayMonday), PERIOD_DAYS)\n        return targetIdx < currentIdx + 2L\n    }\n\n    private fun showSurroundingDaysListSheet('
H_MARKER = '                val dayHeaderRow = LinearLayout(context).apply {\n                    orientation = HORIZONTAL\n                    gravity = Gravity.CENTER_VERTICAL\n                }\n                dayHeaderRow.addView(\n                    TextView(context).apply {\n                        text = "$dow ${entry.date.format(FMT_SHORT_DATE)}"\n                        setTextColor(if (isSelectedDay) accentColor else primaryColor)\n                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)\n                        setTypeface(null, Typeface.BOLD)\n                        UiStyleHelper.applyTabularNums(this)\n                    }\n                )\n                if (holiday != null) {\n                    dayHeaderRow.addView(\n                        TextView(context).apply {\n                            text = holiday\n                            setTextColor(holidayColor)\n                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)\n                            setTypeface(null, Typeface.BOLD)\n                            setPadding(dp(8), 0, 0, 0)\n                        },\n                        LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)\n                    )\n                }\n                dayCard.addView(dayHeaderRow)'
H_REPLACEMENT = '                val dayHeaderRow = LinearLayout(context).apply {\n                    orientation = HORIZONTAL\n                    gravity = Gravity.CENTER_VERTICAL\n                }\n                dayHeaderRow.addView(\n                    TextView(context).apply {\n                        text = "$dow ${entry.date.format(FMT_SHORT_DATE)}"\n                        setTextColor(if (isSelectedDay) accentColor else primaryColor)\n                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)\n                        setTypeface(null, Typeface.BOLD)\n                        UiStyleHelper.applyTabularNums(this)\n                    }\n                )\n                if (holiday != null) {\n                    dayHeaderRow.addView(\n                        TextView(context).apply {\n                            text = holiday\n                            setTextColor(holidayColor)\n                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)\n                            setTypeface(null, Typeface.BOLD)\n                            setPadding(dp(8), 0, 0, 0)\n                        },\n                        LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)\n                    )\n                } else {\n                    dayHeaderRow.addView(\n                        View(context),\n                        LayoutParams(0, 1, 1f)\n                    )\n                }\n                if (!DemoModeHelper.isDemoEnabled(context) &&\n                    UrlNormalizer.getSavedBaseUrl(context).isNotBlank() &&\n                    !isNewRequestBlockedForPeriod(entry.date)\n                ) {\n                    val quickAddChip = TextView(context).apply {\n                        text = if (en) "+ Request" else "+ Toive"\n                        setTextColor(softColor)\n                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)\n                        setTypeface(null, Typeface.BOLD)\n                        background = UiStyleHelper.rippleHairlineBg(context, btnBg, 99f)\n                        setPadding(dp(8), dp(3), dp(8), dp(3))\n                        setOnClickListener {\n                            UiStyleHelper.performTickHaptic(it)\n                            dialog.dismiss()\n                            onOpenRequestSheet(\n                                entry.date,\n                                null,\n                                if (en) "New request (${entry.date.format(FMT_DATE_PADDED)})"\n                                else "Uusi toive (${entry.date.format(FMT_DATE_PADDED)})"\n                            )\n                        }\n                    }\n                    dayHeaderRow.addView(\n                        quickAddChip,\n                        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {\n                            marginStart = dp(6)\n                        }\n                    )\n                }\n                dayCard.addView(dayHeaderRow)'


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

    if "private fun isNewRequestBlockedForPeriod(" not in text and "    private fun showSurroundingDaysListSheet(" in text:
        text = text.replace("    private fun showSurroundingDaysListSheet(", NS_HELPER_BLOCK, 1)
        print("  [PÄIVITETTY] NativeShiftsView: lisätty isNewRequestBlockedForPeriod")

    if "val quickAddChip = TextView(context).apply {" not in text and H_MARKER in text:
        text = text.replace(H_MARKER, H_REPLACEMENT, 1)
        print("  [PÄIVITETTY] NativeShiftsView: lisätty hillitty + Toive -painike viikkoluettelon sallituille päiville")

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
    if ns_p is None:
        print("[VIRHE] NativeShiftsView.kt ei löytynyt")
        return 1
    print(f"Käsitellään: {ns_p}")
    if patch_native_shifts_view(ns_p):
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
