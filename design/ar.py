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


def _font(size, bold=False):
    key = (size, bold)
    if key not in _cache:
        _cache[key] = ImageFont.truetype(FONT_PATH, size)
    return _cache[key]


def _shape(text):
    return get_display(arabic_reshaper.reshape(text))


def width(text, size, bold=False):
    return _font(size, bold).getlength(_shape(text))


def draw(img, xy, text, size, color, anchor="right", bold=False):
    from PIL import ImageDraw
    if not text:
        return 0
    d = ImageDraw.Draw(img)
    a = {"right": "ra", "center": "ma", "left": "la"}[anchor]
    kw = dict(font=_font(size, bold), fill=color, anchor=a)
    if bold:
        kw["stroke_width"] = 1
        kw["stroke_fill"] = color
    d.text(xy, _shape(text), **kw)
    return width(text, size, bold)
