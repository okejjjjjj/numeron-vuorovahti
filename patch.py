#!/usr/bin/env python3
# Numeron Vuorovahti – Idempotentti patch.py:
# 1. Päivittää kuvakeresurssit (mipmap-*/ic_launcher.png ja drawable/ic_launcher_foreground.png), jos lähdekuva löytyy juuresta
# 2. Korottaa versionCode +1 ja versionName +1 tiedostossa app/build.gradle.kts vain, jos muutoksia syntyi

import re
import sys
from pathlib import Path

try:
    from PIL import Image
except ImportError:
    Image = None


def find_file(filename: str) -> Path | None:
    candidates = [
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


def find_res_root() -> Path:
    for c in [Path("app/src/main/res"), Path("src/main/res")]:
        if c.exists():
            return c
    return Path("app/src/main/res")


def read_text_keep_nl(path: Path) -> tuple[str, str]:
    raw = path.read_bytes().decode("utf-8")
    nl = "\r\n" if "\r\n" in raw else "\n"
    return raw.replace("\r\n", "\n"), nl


def write_text_keep_nl(path: Path, content: str, nl: str) -> None:
    out = content.replace("\r\n", "\n")
    if nl == "\r\n":
        out = out.replace("\n", "\r\n")
    path.write_bytes(out.encode("utf-8"))


def find_icon_source() -> Path | None:
    for name in ["12366.jpg", "12366.png", "icon_master.png", "icon_master.jpg", "icon_source.png", "icon_source.jpg"]:
        p = Path(name)
        if p.exists() and p.is_file():
            return p
    return None


def patch_icons() -> bool:
    src_path = find_icon_source()
    if src_path is None:
        print("  [OHITETTU] Kuvalähdettä (esim. 12366.jpg) ei löytynyt juuresta")
        return False
    if Image is None:
        print("  [VAROITUS] Pillow (PIL) ei ole saatavilla; kuvakkeita ei voitu generoida")
        return False

    res_root = find_res_root()
    im = Image.open(src_path).convert("RGBA")
    w, h = im.size
    side = min(w, h)
    square = im.crop(((w - side) // 2, (h - side) // 2, (w + side) // 2, (h + side) // 2))

    mipmaps = {
        "mipmap-mdpi": 48,
        "mipmap-hdpi": 72,
        "mipmap-xhdpi": 96,
        "mipmap-xxhdpi": 144,
        "mipmap-xxxhdpi": 192,
    }
    for folder, px in mipmaps.items():
        out_dir = res_root / folder
        out_dir.mkdir(parents=True, exist_ok=True)
        square.resize((px, px), Image.Resampling.LANCZOS).save(out_dir / "ic_launcher.png")

    fg_size = 432
    fg_canvas = Image.new("RGBA", (fg_size, fg_size), (0, 0, 0, 0))
    inner_px = int(fg_size * 0.68)
    inner_im = square.resize((inner_px, inner_px), Image.Resampling.LANCZOS).convert("RGBA")
    fg_canvas.paste(inner_im, ((fg_size - inner_px) // 2, (fg_size - inner_px) // 2), inner_im)
    fg_path = res_root / "drawable" / "ic_launcher_foreground.png"
    fg_path.parent.mkdir(parents=True, exist_ok=True)
    fg_canvas.save(fg_path)

    print(f"  [PÄIVITETTY] Kuvakkeet luotu lähteestä {src_path.name} ({w}x{h} -> mipmap + drawable/ic_launcher_foreground.png)")
    return True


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
    changed_count = 0

    if patch_icons():
        changed_count += 1

    gr_p = find_file("build.gradle.kts")
    if gr_p is not None:
        print(f"Käsitellään: {gr_p}")
        if patch_build_gradle(gr_p, should_bump=(changed_count > 0)):
            changed_count += 1

    print(f"\nValmis! Muokattuja kokonaisuuksia/tiedostoja: {changed_count}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
