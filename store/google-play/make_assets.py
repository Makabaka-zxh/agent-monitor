"""Generate Google Play listing graphics from the shipped app icon.

python store/google-play/make_assets.py            -> icon-512.png, feature-graphic.png
python store/google-play/make_assets.py shots DIR  -> frames raw phone screenshots in DIR into
                                                      1080x1920 listing screenshots (9:16)
"""
from __future__ import annotations

import pathlib
import sys

from PIL import Image, ImageDraw, ImageFilter, ImageFont

HERE = pathlib.Path(__file__).resolve().parent
ROOT = HERE.parents[1]
ICON = ROOT / "android" / "res" / "mipmap" / "ic_launcher.png"
FONT = ROOT / "android" / "assets" / "fonts" / "MiSans-Regular.ttf"
BG = (15, 17, 21)
INK = (232, 234, 240)
MUTED = (160, 168, 184)


def font(size: int) -> ImageFont.FreeTypeFont:
    return ImageFont.truetype(str(FONT), size)


def icon_512() -> None:
    icon = Image.open(ICON).convert("RGBA").resize((512, 512), Image.LANCZOS)
    square = Image.new("RGBA", (512, 512), (255, 255, 255, 255))
    square.alpha_composite(icon)
    square.save(HERE / "icon-512.png")


def feature_graphic() -> None:
    canvas = Image.new("RGB", (1024, 500), BG)
    glow = Image.new("RGBA", (1024, 500), (0, 0, 0, 0))
    draw = ImageDraw.Draw(glow)
    draw.ellipse((-120, 120, 520, 620), fill=(58, 120, 255, 46))
    draw.ellipse((560, -180, 1180, 380), fill=(46, 196, 110, 40))
    glow = glow.filter(ImageFilter.GaussianBlur(90))
    canvas.paste(glow, (0, 0), glow)
    tile = Image.new("RGBA", (220, 220), (255, 255, 255, 255))
    tile.alpha_composite(Image.open(ICON).convert("RGBA").resize((220, 220), Image.LANCZOS))
    mask = Image.new("L", (220, 220), 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, 219, 219), radius=52, fill=255)
    canvas.paste(tile.convert("RGB"), (92, 140), mask)
    draw = ImageDraw.Draw(canvas)
    draw.text((360, 150), "Monitor", font=font(76), fill=INK)
    draw.text((362, 252), "AI coding tasks on every computer,", font=font(32), fill=MUTED)
    draw.text((362, 296), "right in your pocket.", font=font(32), fill=MUTED)
    draw.text((362, 360), "Codex · Claude Code · Antigravity", font=font(24), fill=(120, 160, 255))
    canvas.save(HERE / "feature-graphic.png")


def frame_screenshots(source: pathlib.Path, captions: dict[str, str]) -> None:
    out = HERE / "screenshots"
    out.mkdir(exist_ok=True)
    for shot in sorted(source.glob("*.png")):
        canvas = Image.new("RGB", (1080, 1920), BG)
        draw = ImageDraw.Draw(canvas)
        caption = captions.get(shot.stem, "")
        top = 70
        if caption:
            box = draw.textbbox((0, 0), caption, font=font(54))
            draw.text(((1080 - (box[2] - box[0])) // 2, top), caption, font=font(54), fill=INK)
            top += 130
        phone = Image.open(shot).convert("RGB")
        height = 1920 - top - 60
        width = int(phone.width * height / phone.height)
        phone = phone.resize((width, height), Image.LANCZOS)
        mask = Image.new("L", phone.size, 0)
        ImageDraw.Draw(mask).rounded_rectangle((0, 0, width - 1, height - 1), radius=44, fill=255)
        canvas.paste(phone, ((1080 - width) // 2, top), mask)
        canvas.save(out / f"{shot.stem}.png")


if __name__ == "__main__":
    if len(sys.argv) > 2 and sys.argv[1] == "shots":
        import json
        source = pathlib.Path(sys.argv[2])
        captions_file = source / "captions.json"
        frame_screenshots(source, json.loads(captions_file.read_text(encoding="utf-8")) if captions_file.exists() else {})
    else:
        icon_512()
        feature_graphic()
