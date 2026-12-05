#!/usr/bin/env python3
# Numeron Vuorovahti - Korjaus Osa 2:n erotettujen tiedostojen puuttuviin importteihin (patch.py)
# - NativeShiftsGridRenderer.kt: lisää puuttuvat importit (ChronoUnit, View.MeasureSpec)
# - NativeStampShiftLogic.kt: lisää puuttuvat importit (GradientDrawable, ImageView, Instant, ZoneId, YearMonth, abs)
# - Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa sen.

import re
import sys
from pathlib import Path


def find_pkg_dir() -> Path | None:
    for c in [
        Path("app/src/main/java/fi/numeron/vuorovahti"),
        Path("src/main/java/fi/numeron/vuorovahti"),
    ]:
        if c.exists() and c.is_dir():
            return c
    for p in Path(".").rglob("MainActivity.kt"):
        if ".git" not in p.parts and "build" not in p.parts:
            return p.parent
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


def ensure_import_exact(text: str, import_line: str) -> str:
    if re.search(r"^" + re.escape(import_line) + r"\s*$", text, flags=re.MULTILINE):
        return text
    matches = list(re.finditer(r"^import [^\n]+$", text, flags=re.MULTILINE))
    if matches:
        last = matches[-1]
        return text[: last.end()] + "\n" + import_line + text[last.end() :]
    return import_line + "\n" + text


def patch_imports(path: Path, imports_to_add: list[str]) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    for imp in imports_to_add:
        text = ensure_import_exact(text, imp)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.name}: lisätty puuttuvat importit")
        return True
    print(f"  [OK - jo sovellettu] {path.name}")
    return False


def main() -> int:
    pkg = find_pkg_dir()
    if pkg is None:
        print("[VIRHE] Paketinhakemistoa fi/numeron/vuorovahti ei löytynyt.")
        return 1

    targets = [
        (
            "NativeShiftsGridRenderer.kt",
            [
                "import android.view.View.MeasureSpec",
                "import java.time.temporal.ChronoUnit",
            ],
        ),
        (
            "NativeStampShiftLogic.kt",
            [
                "import android.graphics.drawable.GradientDrawable",
                "import android.widget.ImageView",
                "import java.time.Instant",
                "import java.time.YearMonth",
                "import java.time.ZoneId",
                "import kotlin.math.abs",
            ],
        ),
    ]

    changed = 0
    for fname, imps in targets:
        p = pkg / fname
        if p.exists():
            print(f"Käsitellään: {p}")
            if patch_imports(p, imps):
                changed += 1
        else:
            print(f"  [VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
