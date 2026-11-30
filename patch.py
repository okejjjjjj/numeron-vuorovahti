#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2-with-light-theme) – Väliaikaisen leimausruututestin poistoskripti:
- SettingsDialogHelper.kt:
  * Poistaa väliaikaisen "Testaa leimausruutu (10 s)" -painikkeen ja sen klikkauskuuntelijan
- QuickStampActivity.kt:
  * Poistaa väliaikaisen IS_PREVIEW-testihaaran ja sen käyttämän Random-importin
  * Säilyttää kaikki uudet kaksiosaiset toivotukset, ulkoasupäivitykset ja animaatiot ennallaan
- app/build.gradle.kts:
  * Nostaa versionCode +1 ja versionName +1 vain tiedostojen muuttuessa (idempotentti)
"""

import re
import sys
from pathlib import Path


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
    newline = "\r\n" if "\r\n" in raw else "\n"
    return raw.replace("\r\n", "\n"), newline


def write_text_keep_nl(path: Path, content: str, newline: str) -> None:
    normalized = content.replace("\r\n", "\n")
    if newline == "\r\n":
        normalized = normalized.replace("\n", "\r\n")
    path.write_bytes(normalized.encode("utf-8"))


def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    btn_block = """

        val btnTestStampScreen = Button(context).apply {
            text = if (en) "Test stamp screen (10 s)" else "Testaa leimausruutu (10 s)"
            styleButton(this, themeBtnHex, themeBorderHex, themeAccent)
        }
        toolsCard.addView(btnTestStampScreen)"""

    if btn_block in text:
        text = text.replace(btn_block, "", 1)
        print("  [PÄIVITETTY] SettingsDialogHelper: poistettu btnTestStampScreen-painike")
    else:
        print("  [OK - jo poistettu] SettingsDialogHelper: btnTestStampScreen-painike")

    click_block = """
        btnTestStampScreen.setOnClickListener {
            dialog.dismiss()
            val previewIntent = Intent(context, QuickStampActivity::class.java).apply {
                putExtra("IS_PREVIEW", true)
                putExtra("PREVIEW_DELAY_MS", 10_000L)
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(previewIntent)
        }"""

    if click_block in text:
        text = text.replace(click_block, "", 1)
        print("  [PÄIVITETTY] SettingsDialogHelper: poistettu btnTestStampScreen-kuuntelija")
    else:
        print("  [OK - jo poistettu] SettingsDialogHelper: btnTestStampScreen-kuuntelija")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_quick_stamp_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    preview_block = """

        // Väliaikainen testi: satunnainen leimausruudun esikatselu ilman oikeaa leimausta
        if (incoming?.getBooleanExtra("IS_PREVIEW", false) == true) {
            val previewEnding = Random.nextBoolean()
            val previewCloseMs = incoming.getLongExtra("PREVIEW_DELAY_MS", 10_000L).coerceIn(2_000L, 30_000L)
            val targetText = if (en) {
                if (previewEnding) "Out" else "In"
            } else {
                if (previewEnding) "Ulos" else "Sisään"
            }
            val actionTitle = if (en) {
                if (previewEnding) "Clocking out" else "Clocking in"
            } else {
                if (previewEnding) "Leimataan ulos" else "Leimataan sisään"
            }
            val dirColor = Color.parseColor(if (previewEnding) "#EA580C" else "#16A34A")
            accentBar.setBackgroundColor(dirColor)
            progressBar.indeterminateTintList = ColorStateList.valueOf(dirColor)
            titleText.text = actionTitle
            statusText.text = if (en) "Previewing stamp screen ($targetText)…" else "Esikatsellaan leimausruutua ($targetText)…"

            val randomCtx = if (previewEnding) {
                listOf(
                    GreetingContext.VACATION_START,
                    GreetingContext.LONG_BREAK,
                    GreetingContext.FREE_WEEKEND,
                    GreetingContext.HOLIDAY_TOMORROW,
                    GreetingContext.DAY_OFF_TOMORROW,
                    GreetingContext.NIGHT_SHIFT_END,
                    GreetingContext.NORMAL_OUT
                ).random()
            } else {
                listOf(
                    GreetingContext.LAST_BEFORE_VACATION,
                    GreetingContext.LAST_BEFORE_WEEKEND,
                    GreetingContext.NORMAL_IN
                ).random()
            }
            val sampleHoliday = if (randomCtx == GreetingContext.HOLIDAY_TOMORROW) {
                if (en) {
                    listOf("Midsummer Eve", "Christmas Eve", "May Day", "Independence Day").random()
                } else {
                    listOf("Juhannusaatto", "Jouluaatto", "Vappu", "Itsenäisyyspäivä").random()
                }
            } else {
                null
            }
            applyGreetingPayload(buildGreeting(previewEnding, forcedContext = randomCtx, forcedHolidayName = sampleHoliday))

            activeJob = scope.launch {
                delay(550L)
                val nowTime = LocalTime.now().format(FMT_TIME)
                val secs = (previewCloseMs / 1000L).toInt()
                showFinalState(
                    title = if (en) "Stamp confirmed (Test)" else "Leimaus vahvistettu (Testi)",
                    subtitle = if (en) {
                        "$targetText • at $nowTime • Tap to close (${secs}s)"
                    } else {
                        "$targetText • klo $nowTime • Napauta sulkeaksesi ($secs s)"
                    },
                    style = ResultStyle.SUCCESS,
                    closeDelayMs = previewCloseMs
                )
            }
            return
        }"""

    if preview_block in text:
        text = text.replace(preview_block, "", 1)
        print("  [PÄIVITETTY] QuickStampActivity: poistettu väliaikainen IS_PREVIEW-esikatselu")
    else:
        print("  [OK - jo poistettu] QuickStampActivity: IS_PREVIEW-esikatselu")

    random_import = "import kotlin.random.Random\n"
    if random_import in text and "Random." not in text:
        text = text.replace(random_import, "", 1)
        print("  [PÄIVITETTY] QuickStampActivity: poistettu käyttämätön Random-import")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_build_gradle(path: Path, should_bump: bool) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if should_bump:
        m_code = re.search(r"versionCode\s*=\s*(\d+)", text)
        if m_code:
            old_code = int(m_code.group(1))
            new_code = old_code + 1
            text = text[:m_code.start()] + f"versionCode = {new_code}" + text[m_code.end():]
            print(f"  [PÄIVITETTY] versionCode {old_code} -> {new_code}")

        m_name = re.search(r'versionName\s*=\s*"(\d+)\.(\d+)\.(\d+)"', text)
        if m_name:
            maj, minor, patch_num = int(m_name.group(1)), int(m_name.group(2)), int(m_name.group(3))
            old_name = f"{maj}.{minor}.{patch_num}"
            new_name = f"{maj}.{minor}.{patch_num + 1}"
            text = text[:m_name.start()] + f'versionName = "{new_name}"' + text[m_name.end():]
            print(f'  [PÄIVITETTY] versionName "{old_name}" -> "{new_name}"')
    else:
        print("  [OK - jo sovellettu] versiota ei koroteta toistuvassa ajossa")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def main() -> int:
    changed = 0
    missing = 0

    for filename, fn in [
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
        ("QuickStampActivity.kt", patch_quick_stamp_activity),
    ]:
        fpath = find_file(filename)
        if fpath is None:
            print(f"[VIRHE] {filename} ei löytynyt!")
            missing += 1
            continue
        print(f"Käsitellään: {fpath}")
        if fn(fpath):
            changed += 1

    total_changed = changed
    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=(changed > 0)):
            total_changed += 1
    else:
        print("[EI LÖYTYNYT] build.gradle.kts")

    print(f"\nValmis! Muokattuja tiedostoja: {total_changed}.")
    return 1 if missing > 0 else 0


if __name__ == "__main__":
    sys.exit(main())
