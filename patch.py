#!/usr/bin/env python3
# Numeron Vuorovahti - Korjaus BackgroundAuthHelper.kt:n submitLoginForm()-allekirjoitukseen (patch.py)
# - Lisää puuttuvan `context: Context? = null` -parametrin submitLoginForm()-metodiin
#   (edellisessä patchissa ehto `"context: Context? = null" not in text` osui clearSessionCache()-metodiin)
# - Välittää context-parametrin myös ensureAuthenticatedSession():n submitLoginForm()-kutsussa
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


def patch_background_auth_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_sig = """    private fun submitLoginForm(
        baseUrl: String,
        username: String,
        password: String,
        cookieStore: MutableMap<String, String>
    ): LoginAttempt {"""

    new_sig = """    private fun submitLoginForm(
        baseUrl: String,
        username: String,
        password: String,
        cookieStore: MutableMap<String, String>,
        context: Context? = null
    ): LoginAttempt {"""

    if old_sig in text:
        text = text.replace(old_sig, new_sig, 1)

    old_bg_call = "            when (val attempt = submitLoginForm(baseUrl, username, password, cookieStore)) {"
    new_bg_call = "            when (val attempt = submitLoginForm(baseUrl, username, password, cookieStore, context)) {"
    if old_bg_call in text:
        text = text.replace(old_bg_call, new_bg_call, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] BackgroundAuthHelper.kt: lisätty context: Context? = null submitLoginForm()-metodiin")
        return True
    print("  [OK - jo sovellettu] BackgroundAuthHelper.kt")
    return False


def main() -> int:
    p = find_file("BackgroundAuthHelper.kt")
    if p is None:
        print("[VIRHE] BackgroundAuthHelper.kt ei löytynyt.")
        return 1
    print(f"Käsitellään: {p}")
    changed = 1 if patch_background_auth_helper(p) else 0
    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
