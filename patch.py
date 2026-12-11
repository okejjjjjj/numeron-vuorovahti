#!/usr/bin/env python3
# Numeron Vuorovahti - Pieni korjauspatchi Android strings.xml -heittomerkkeihin (patch.py)
#
# Korjaa :app:mergeDebugResources -virheen tiedostossa `app/src/main/res/values/strings.xml`:
# suojaa suojaamattomat heittomerkit (`'` -> `\'`) merkkijonoissa `app_ann_past_fetch_body`
# ja `app_ann_feedback_body` (sekä varmuuden vuoksi kaikissa muissa `app_ann_*`-merkkijonoissa).
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
import sys
from pathlib import Path


def find_repo_root() -> Path | None:
    for c in [Path("."), Path("numeron-vuorovahti-2-with-light-theme")]:
        if (c / "app/src/main/res/values/strings.xml").is_file():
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


def fix_unescaped_apostrophes(path: Path, label: str) -> bool:
    if not path.exists():
        print(f"  [VIRHE] Tiedostoa ei löytynyt: {label}")
        return False

    text, nl = read_text_keep_nl(path)
    orig = text

    # Suojaa suojaamattomat heittomerkit kaikissa app_ann_* -merkkijonoissa
    tag_pat = re.compile(
        r'(<string name="app_ann_[a-zA-Z0-9_]+"[^>]*>)([\s\S]*?)(</string>)'
    )

    def repl(m: re.Match) -> str:
        open_tag, body, close_tag = m.group(1), m.group(2), m.group(3)
        fixed_body = re.sub(r"(?<!\\)'", r"\'", body)
        return open_tag + fixed_body + close_tag

    text = tag_pat.sub(repl, text)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [KORJATTU] {label}")
        return True
    print(f"  [OK - jo korjattu] {label}")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    res = root / "app/src/main/res"
    changed = 0
    for rel in ["values/strings.xml", "values-fi/strings.xml"]:
        if fix_unescaped_apostrophes(res / rel, rel):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
