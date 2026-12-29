#!/usr/bin/env python3
"""Genera le immagini richieste dalla scheda Play Store."""
from pathlib import Path
import shutil

import cairosvg
from PIL import Image, ImageDraw, ImageFont, ImageFilter

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / 'store' / 'assets'
OUT.mkdir(parents=True, exist_ok=True)

VECTOR_SVG = '''<svg xmlns="http://www.w3.org/2000/svg" width="108" height="108" viewBox="0 0 108 108">
<path fill="#092727" d="M24 0H84Q108 0 108 24V84Q108 108 84 108H24Q0 108 0 84V24Q0 0 24 0"/>
<g transform="rotate(-40 54 54)" fill="none" stroke-linecap="round">
<path stroke="#65E6BB" stroke-width="10" d="M46 36H32A18 18 0 0 0 32 72H46"/>
<path stroke="#B3D9FF" stroke-width="10" d="M62 36H76A18 18 0 0 1 76 72H62"/>
<path stroke="#FFFFFF" stroke-width="10" d="M39 54H69"/>
</g></svg>'''

def font(size, bold=False):
    base = '/usr/share/fonts/truetype/dejavu/DejaVuSans'
    return ImageFont.truetype(base + ('-Bold.ttf' if bold else '.ttf'), size)

def rounded_shadow(base, xy, radius, size, opacity=90):
    shadow = Image.new('RGBA', base.size, (0, 0, 0, 0))
    draw = ImageDraw.Draw(shadow)
    draw.rounded_rectangle((xy[0], xy[1], xy[0] + size, xy[1] + size), radius=radius,
                           fill=(0, 0, 0, opacity))
    shadow = shadow.filter(ImageFilter.GaussianBlur(18))
    base.alpha_composite(shadow)

def main():
    icon_svg = OUT / 'icon.svg'
    icon_svg.write_text(VECTOR_SVG)
    cairosvg.svg2png(bytestring=VECTOR_SVG.encode(), write_to=str(OUT / 'icon-512.png'),
                     output_width=512, output_height=512)

    canvas = Image.new('RGBA', (1024, 500), (6, 29, 31, 255))
    draw = ImageDraw.Draw(canvas)
    for x in range(1024):
        blend = x / 1023
        color = (int(6 + 10 * blend), int(29 + 17 * blend), int(31 + 14 * blend), 255)
        draw.line((x, 0, x, 500), fill=color)
    for radius, alpha in ((360, 18), (260, 22), (170, 26)):
        draw.ellipse((760 - radius, 250 - radius, 760 + radius, 250 + radius),
                     outline=(101, 230, 187, alpha), width=2)

    icon = Image.open(OUT / 'icon-512.png').convert('RGBA').resize((150, 150), Image.Resampling.LANCZOS)
    rounded_shadow(canvas, (72, 172), 34, 150)
    canvas.alpha_composite(icon, (72, 172))
    draw.text((250, 164), 'Innesto', font=font(76, True), fill=(238, 252, 247, 255))
    draw.text((252, 256), 'Il tuo PC, in tasca', font=font(37), fill=(143, 231, 202, 255))
    draw.text((252, 312), 'File, audio, desktop',
              font=font(23), fill=(190, 214, 210, 255))
    draw.text((252, 346), 'e automazioni',
              font=font(23), fill=(190, 214, 210, 255))

    shots = []
    for name in ('android-home.png', 'android-pc.png'):
        path = ROOT / 'docs' / 'screenshots' / name
        image = Image.open(path).convert('RGBA')
        image = image.resize((165, 330), Image.Resampling.LANCZOS)
        shots.append(image)
    card = Image.new('RGBA', (390, 374), (0, 0, 0, 0))
    card_draw = ImageDraw.Draw(card)
    card_draw.rounded_rectangle((0, 8, 390, 366), radius=28, fill=(9, 39, 39, 235))
    card.alpha_composite(shots[0], (26, 26))
    card.alpha_composite(shots[1], (198, 26))
    canvas.alpha_composite(card, (600, 62))
    canvas.convert('RGB').save(OUT / 'feature-graphic-1024x500.png', quality=95)

    tv = Image.new('RGBA', (320, 180), (9, 39, 39, 255))
    small = Image.open(OUT / 'icon-512.png').convert('RGBA').resize((104, 104), Image.Resampling.LANCZOS)
    tv.alpha_composite(small, (28, 38))
    tv_draw = ImageDraw.Draw(tv)
    tv_draw.text((150, 62), 'Innesto', font=font(34, True), fill=(238, 252, 247, 255))
    tv.convert('RGB').save(OUT / 'tv-banner-320x180.png', quality=95)

    for index, name in enumerate(('android-home.png', 'android-pc.png', 'android-scambio.png'), 1):
        shutil.copy2(ROOT / 'docs' / 'screenshots' / name, OUT / f'phone-{index}-{name}')

if __name__ == '__main__':
    main()
