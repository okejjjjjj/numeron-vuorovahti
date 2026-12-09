#!/usr/bin/env python3
# Numeron Vuorovahti - Live-ilmoituksen pilleriteksti (minuuttilaskuri) & aikajanan 100 % -päivitys (patch.py)
#
# 1. ShiftReminderReceiver.kt:
#    - Asettaa setShortCriticalText("$minsLeft min") myös viimeisen 5 minuutin aikana,
#      jottei OxygenOS/OnePlus Live Alerts putoa näyttämään katkeavaa pitkää otsikkoa
#      ("Vuoro alkaa kl"). Pitää samalla setUsesChronometer(true) + setChronometerCountDown(true)
#      päällä avattua ilmoitusvarjoa varten.
#    - Nostaa hasFutureCountdown-rajan 15 s -> 30 s, jotta aikajana (ProgressStyle)
#      nousee luotettavasti 100 %:iin ja pilleri vaihtuu leimaustekstiin tasan vuoron alkaessa.
#    - Pienentää seuraavan päivityshälytyksen alarajan 15 s -> 10 s, jotta viimeinen
#      targetTimeMs-päivitys osuu tarkemmin kohdalleen.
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


def patch_shift_reminder_receiver(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_threshold = "            val hasFutureCountdown = hasTargetTime && remainingMs > 15_000L"
    new_threshold = "            val hasFutureCountdown = hasTargetTime && remainingMs > 30_000L"
    if old_threshold in text:
        text = text.replace(old_threshold, new_threshold, 1)

    old_pill_block = """            if (showLiveCountdownInPill) {
                // Viimeisen 5 minuutin aikana jätetään setShortCriticalText pois,
                // jolloin pillerissä näkyy suoraan juokseva alaspäinlaskuri.
                builder
                    .setWhen(targetTimeMs)
                    .setShowWhen(true)
                    .setUsesChronometer(true)
                    .setChronometerCountDown(true)
            } else {
                builder
                    .setShortCriticalText(fallbackChipText)
                    .setShowWhen(false)
            }"""

    new_pill_block = """            if (showLiveCountdownInPill) {
                // Asetetaan lyhyt minuuttilaskuri setShortCriticalText-kenttään, jotta
                // myös OxygenOS/OnePlus Live Alerts -pilleri näyttää laskurin eikä katkeavaa otsikkoa.
                val minsLeft = ((remainingMs + 59_999L) / 60_000L).coerceAtLeast(1L)
                builder
                    .setShortCriticalText("$minsLeft min")
                    .setWhen(targetTimeMs)
                    .setShowWhen(true)
                    .setUsesChronometer(true)
                    .setChronometerCountDown(true)
            } else {
                builder
                    .setShortCriticalText(fallbackChipText)
                    .setShowWhen(false)
            }"""

    if old_pill_block in text:
        text = text.replace(old_pill_block, new_pill_block, 1)

    old_trigger = "                    triggerAtMs = maxOf(nowMs + 15_000L, nextUpdateMs),"
    new_trigger = "                    triggerAtMs = maxOf(nowMs + 10_000L, nextUpdateMs),"
    if old_trigger in text:
        text = text.replace(old_trigger, new_trigger, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderReceiver.kt: Live-pillerin minuuttilaskuri & 100 % aikajana")
        return True
    print("  [OK - jo sovellettu] ShiftReminderReceiver.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    p = root / "app/src/main/java/fi/numeron/vuorovahti/ShiftReminderReceiver.kt"
    if not p.exists():
        print("[VIRHE] Tiedostoa ei löytynyt: ShiftReminderReceiver.kt")
        return 1

    changed = 1 if patch_shift_reminder_receiver(p) else 0
    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
