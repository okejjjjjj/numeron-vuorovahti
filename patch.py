#!/usr/bin/env python3
# Numeron Vuorovahti - Korjaus NumeronRequestsApi.kt:n kahteen puuttuvaan viittaukseen (patch.py)
# - Lisää puuttuvan PREFS_NAME-vakion
# - Muuttaa loadCachedRequests(...) -> NumeronCacheStore.loadCachedRequests(...)
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa sen.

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


def patch_numeron_requests_api(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if 'private const val PREFS_NAME = "NumeronPrefs"' not in text:
        anchor = "internal object NumeronRequestsApi {\n"
        if anchor in text:
            text = text.replace(
                anchor,
                anchor + '\n    private const val PREFS_NAME = "NumeronPrefs"\n',
                1,
            )

    old_call = "val cached = loadCachedRequests(context, filter)"
    new_call = "val cached = NumeronCacheStore.loadCachedRequests(context, filter)"
    if old_call in text:
        text = text.replace(old_call, new_call, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronRequestsApi.kt: PREFS_NAME & NumeronCacheStore.loadCachedRequests")
        return True
    print("  [OK - jo sovellettu] NumeronRequestsApi.kt")
    return False


def main() -> int:
    p = find_file("NumeronRequestsApi.kt")
    if p is None:
        print("[VIRHE] NumeronRequestsApi.kt ei löytynyt.")
        return 1
    print(f"Käsitellään: {p}")
    changed = 1 if patch_numeron_requests_api(p) else 0
    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
