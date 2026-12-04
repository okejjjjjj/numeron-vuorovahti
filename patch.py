#!/usr/bin/env python3
# Numeron Vuorovahti - Idempotentti pikakorjaus (patch.py)
# - Korjaa ShiftReminderReceiver.kt:n return@launch -> return@launchIo AppCoroutines.launchIo-lohkossa.
# - Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa sen.

import sys
from pathlib import Path


def find_file(filename: str) -> Path | None:
    for c in [
        Path("app/src/main/java/fi/numeron/vuorovahti") / filename,
        Path("src/main/java/fi/numeron/vuorovahti") / filename,
        Path(filename),
    ]:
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


def patch_shift_reminder_receiver(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_block = """                AppCoroutines.launchIo {
                    try {
                        if (BackgroundAuthHelper.isCredentialBlocked(appCtx)) return@launch
                        val state = withTimeoutOrNull(12_000L) {
                            NumeronApiClient.fetchStampingState(appCtx, forceRefreshSession = false)
                        } ?: return@launch"""

    new_block = """                AppCoroutines.launchIo {
                    try {
                        if (BackgroundAuthHelper.isCredentialBlocked(appCtx)) return@launchIo
                        val state = withTimeoutOrNull(12_000L) {
                            NumeronApiClient.fetchStampingState(appCtx, forceRefreshSession = false)
                        } ?: return@launchIo"""

    if old_block in text:
        text = text.replace(old_block, new_block, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderReceiver.kt: return@launch -> return@launchIo")
        return True
    print("  [OK - jo korjattu] ShiftReminderReceiver.kt")
    return False


def main() -> int:
    p = find_file("ShiftReminderReceiver.kt")
    if p is None:
        print("[VIRHE] ShiftReminderReceiver.kt ei löytynyt")
        return 1
    print(f"Käsitellään: {p}")
    changed = 1 if patch_shift_reminder_receiver(p) else 0
    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
