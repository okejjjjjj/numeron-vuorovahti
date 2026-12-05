#!/usr/bin/env python3
# Numeron Vuorovahti - Korjaus NumeronApiClient.kt:n loppuosan delegaattilohkoon (patch.py)
# - Poistaa NumeronApiClient.kt:n lopusta 15 käyttämätöntä delegaattifunktiota (L1016..L1066),
#   joista 3 oli muuttunut virheellisesti muotoon `fun NumeronCacheStore.<nimi>(...)`.
# - Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa sen.

import re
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


def patch_numeron_api_client(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    marker = '\n    suspend fun fetchRequests(context: Context, filter: String = "active"): RequestsFetchResult ='
    if marker in text:
        idx = text.index(marker)
        # Keep everything before marker and close the object cleanly
        text = text[:idx].rstrip("\n") + "\n}\n"

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronApiClient.kt: poistettu virheellinen loppuosan delegaattilohko (15 funktiota)")
        return True
    print("  [OK - jo sovellettu] NumeronApiClient.kt")
    return False


def main() -> int:
    p = find_file("NumeronApiClient.kt")
    if p is None:
        print("[VIRHE] NumeronApiClient.kt ei löytynyt.")
        return 1
    print(f"Käsitellään: {p}")
    changed = 1 if patch_numeron_api_client(p) else 0
    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
