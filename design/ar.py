# -*- coding: utf-8 -*-
"""Arabic text for the mockups.

PIL cannot shape Arabic on its own, and the fonts checked into the app repo are
Latin-only subsets, so we shape with arabic_reshaper + python-bidi and draw with
DejaVu (the only face in the sandbox that carries Arabic presentation forms).
"""
import arabic_reshaper
from bidi.algorithm import get_display
from PIL import ImageFont

FONT_PATH = "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"
_cache = {}

# Draw in one logical space; multiply coordinates and font sizes on the way out.
# render.set_scale(2) gives every screen at 2160 x 4680.
SCALE = 1.0


def _font(size, bold=False):
    key = (size, bold)
    if key not in _cache:
        _cache[key] = ImageFont.truetype(FONT_PATH, size)
    return _cache[key]


def _shape(text):
    return get_display(arabic_reshaper.reshape(text))


def width(text, size, bold=False):
    return _font(size * SCALE, bold).getlength(_shape(text)) / SCALE


def draw(img, xy, text, size, color, anchor="right", bold=False):
    from PIL import ImageDraw
    if not text:
        return 0
    d = ImageDraw.Draw(img)
    a = {"right": "ra", "center": "ma", "left": "la"}[anchor]
    kw = dict(font=_font(size * SCALE, bold), fill=color, anchor=a)
    if bold:
        kw["stroke_width"] = max(1, round(SCALE))
        kw["stroke_fill"] = color
    d.text((xy[0] * SCALE, xy[1] * SCALE), _shape(text), **kw)
    return width(text, size, bold)
