#!/usr/bin/env python3
# Numeron Vuorovahti – Idempotentti patch.py:
# - Poistaa ankkuripäivän syöttökentän ja muutoksentarkistuksen Asetuksista
# - Siistii tuntisaldon selitetekstin (poistaa "(sairaslomat hyvitetään)")
# - Siistii Google-kalenterisynkronoinnin selitetekstin ("Vie työvuorot ja lomat...")
# - Pehmentää vuorojen värivalikoiman sävyjä hillitymmiksi
# - Korottaa versionCode +1 ja versionName +1 tiedostossa app/build.gradle.kts vain, jos muutoksia syntyi

import re
import sys
from pathlib import Path

ANCHOR_UI_TARGET = '        val savedAnchorIso = prefs.getString("shift_period_anchor_iso", "2026-12-28").orEmpty().trim()\n        val initialAnchorDisplay = try {\n            LocalDate.parse(savedAnchorIso)\n                .with(DayOfWeek.MONDAY)\n                .format(FMT_DATE_DMY)\n        } catch (_: Exception) {\n            "28.12.2026"\n        }\n\n        periodDetailsContainer.addView(\n            createLabel(if (en) "Period start Monday (dd.MM.yyyy)" else "Jakson alkamismaanantai (pp.kk.vvvv)")\n        )\n        val editPeriodAnchor = EditText(context).apply {\n            hint = "28.12.2026"\n            setText(initialAnchorDisplay)\n            inputType = InputType.TYPE_CLASS_TEXT\n            isSingleLine = true\n            styleEditText(this)\n            UiStyleHelper.applyTabularNums(this)\n        }\n        periodDetailsContainer.addView(editPeriodAnchor)\n'
ANCHOR_PARSE_TARGET = '            val rawAnchorInput = editPeriodAnchor.text.toString().trim()\n            val parsedAnchorIso = try {\n                val parsedDate = if (rawAnchorInput.contains(".")) {\n                    val p = rawAnchorInput.split(".").map { it.trim() }\n                    if (p.size == 3) {\n                        LocalDate.of(p[2].toInt(), p[1].toInt(), p[0].toInt())\n                    } else {\n                        LocalDate.of(2026, 12, 28)\n                    }\n                } else {\n                    LocalDate.parse(rawAnchorInput)\n                }\n                parsedDate.with(DayOfWeek.MONDAY).toString()\n            } catch (_: Exception) {\n                prefs.getString("shift_period_anchor_iso", "2026-12-28") ?: "2026-12-28"\n            }\n\n            val anchorChanged = parsedAnchorIso != savedAnchorIso\n'
ANCHOR_PUT_TARGET = '                .putString("shift_period_anchor_iso", parsedAnchorIso)\n'
ANCHOR_CONFIRM_TARGET = '            if (anchorChanged && PeriodBalanceManager.hasAnyBaselines(context)) {\n                showConfirmSheet(\n                    header = if (en) "Shift period start changed" else "Jakson alkamismaanantai vaihtui",\n                    message = if (en) {\n                        "Previously saved comparison hours no longer match the new 3-week boundaries. Reset old comparison hours so tracking starts cleanly from the next new schedule?"\n                    } else {\n                        "Aiemmin tallennetut vertailutunnit eivät enää osu uusiin 3 viikon jaksorajoihin. Nollataanko vanhat vertailutunnit, jotta seuranta alkaa puhtaasti seuraavasta uudesta listasta?"\n                    },\n                    positiveLabel = if (en) "Reset old hours" else "Nollaa vanhat",\n                    negativeLabel = if (en) "Keep old" else "Säilytä vanhat",\n                    positiveDanger = true,\n                    onPositive = {\n                        PeriodBalanceManager.clearAllBaselines(context)\n                        checkSyncDisableAndFinish()\n                    },\n                    onNegative = { checkSyncDisableAndFinish() }\n                )\n            } else {\n                checkSyncDisableAndFinish()\n            }'
BAL_SUB_TARGET = '            subtitle = if (en) {\n                "Compares worked hours against the published schedule (sick leaves are credited). Automatic tracking starts from the next new schedule."\n            } else {\n                "Vertaa toteutuneita tunteja julkaistuun listaan (sairauslomat hyvitetään). Automaattinen seuranta alkaa seuraavasta uudesta listasta."\n            },'
BAL_SUB_REPLACEMENT = '            subtitle = if (en) {\n                "Compares worked hours against the published schedule. Automatic tracking starts from the next new schedule."\n            } else {\n                "Vertaa toteutuneita tunteja julkaistuun listaan. Automaattinen seuranta alkaa seuraavasta uudesta listasta."\n            },'
CAL_SUB_TARGET = '            subtitle = if (en) "Automatically export work shifts and leaves to the selected calendar" else "Vie työvuorot ja poissaolot valittuun kalenteriin automaattisesti",'
CAL_SUB_REPLACEMENT = '            subtitle = if (en) "Automatically export work shifts and vacations to the selected calendar" else "Vie työvuorot ja lomat valittuun kalenteriin automaattisesti",'
COLORS_TARGET = '    val SHIFT_COLOR_CHOICES = listOf(\n        ShiftColorChoice("Basilika (Vihreä)", Color.rgb(11, 128, 67), "Basil (Green)"),\n        ShiftColorChoice("Salvia (Vaaleanvihreä)", Color.rgb(51, 182, 121), "Sage (Light green)"),\n        ShiftColorChoice("Mandariini (Oranssi)", Color.rgb(244, 81, 30), "Tangerine (Orange)"),\n        ShiftColorChoice("Banaani (Keltainen)", Color.rgb(246, 191, 38), "Banana (Yellow)"),\n        ShiftColorChoice("Viinirypäle (Lila)", Color.rgb(142, 36, 170), "Grape (Purple)"),\n        ShiftColorChoice("Mustikka (Sininen)", Color.rgb(63, 81, 181), "Blueberry (Blue)"),\n        ShiftColorChoice("Riikinkukko (Turkoosi)", Color.rgb(3, 155, 229), "Peacock (Turquoise)"),\n        ShiftColorChoice("Flamingo (Vaaleanpunainen)", Color.rgb(230, 124, 115), "Flamingo (Pink)"),\n        ShiftColorChoice("Tomaatti (Punainen)", Color.rgb(213, 0, 0), "Tomato (Red)"),\n        ShiftColorChoice("Grafiitti (Harmaa)", Color.rgb(97, 97, 97), "Graphite (Gray)")\n    )'
COLORS_REPLACEMENT = '    val SHIFT_COLOR_CHOICES = listOf(\n        ShiftColorChoice("Havunvihreä", Color.rgb(22, 101, 74), "Pine Green"),\n        ShiftColorChoice("Salvia", Color.rgb(62, 138, 110), "Sage"),\n        ShiftColorChoice("Meren sininen", Color.rgb(32, 98, 148), "Marine Blue"),\n        ShiftColorChoice("Teräksensininen", Color.rgb(58, 92, 138), "Steel Blue"),\n        ShiftColorChoice("Luumu", Color.rgb(106, 58, 128), "Plum"),\n        ShiftColorChoice("Kanerva", Color.rgb(138, 78, 124), "Heather"),\n        ShiftColorChoice("Kupari", Color.rgb(166, 86, 46), "Copper"),\n        ShiftColorChoice("Okra", Color.rgb(168, 124, 38), "Ochre"),\n        ShiftColorChoice("Ruosteenpunainen", Color.rgb(156, 58, 58), "Rust Red"),\n        ShiftColorChoice("Liuskekivi", Color.rgb(82, 92, 108), "Slate")\n    )'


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


def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if ANCHOR_UI_TARGET in text:
        text = text.replace(ANCHOR_UI_TARGET, "", 1)
        print("  [PÄIVITETTY] SettingsDialogHelper: poistettu ankkuripäivän kenttä")
    if ANCHOR_PARSE_TARGET in text:
        text = text.replace(ANCHOR_PARSE_TARGET, "", 1)
        print("  [PÄIVITETTY] SettingsDialogHelper: poistettu ankkuripäivän jäsentäminen")
    if ANCHOR_PUT_TARGET in text:
        text = text.replace(ANCHOR_PUT_TARGET, "", 1)
        print("  [PÄIVITETTY] SettingsDialogHelper: poistettu ankkuripäivän tallennus")
    if ANCHOR_CONFIRM_TARGET in text:
        text = text.replace(ANCHOR_CONFIRM_TARGET, "                checkSyncDisableAndFinish()", 1)
        print("  [PÄIVITETTY] SettingsDialogHelper: poistettu ankkuripäivän muutosdialogi")

    if BAL_SUB_TARGET in text:
        text = text.replace(BAL_SUB_TARGET, BAL_SUB_REPLACEMENT, 1)
        print("  [PÄIVITETTY] SettingsDialogHelper: poistettu '(sairaslomat hyvitetään)' tuntisaldon selitteestä")

    if CAL_SUB_TARGET in text:
        text = text.replace(CAL_SUB_TARGET, CAL_SUB_REPLACEMENT, 1)
        print("  [PÄIVITETTY] SettingsDialogHelper: muutettu kalenterisynkronoinnin selite muotoon 'Vie työvuorot ja lomat...'")

    if COLORS_TARGET in text:
        text = text.replace(COLORS_TARGET, COLORS_REPLACEMENT, 1)
        print("  [PÄIVITETTY] SettingsDialogHelper: pehmennetty vuorovärivalikoiman sävyjä")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    print("  [OK - ei uusia muutoksia] SettingsDialogHelper")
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
    sdh_p = find_file("SettingsDialogHelper.kt")
    if sdh_p is None:
        print("[VIRHE] SettingsDialogHelper.kt ei löytynyt")
        return 1
    print(f"Käsitellään: {sdh_p}")
    if patch_settings_dialog_helper(sdh_p):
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
