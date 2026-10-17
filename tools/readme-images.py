#!/usr/bin/env python3
# Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
# SPDX-License-Identifier: GPL-3.0-or-later

"""
Builds the README's pictures from screenshots/src: every banner and every row of screenshots is one
image the same width, with the same edges, so they line up down the page. Flat app shots (card-*)
get rounded corners and a soft shadow; the device shots keep their own frame. A caption is a small
dark pill under its shot, readable on GitHub's light and dark pages.

    python3 tools/readme-images.py        (needs Pillow; writes screenshots/row-*.webp)

The card-* pictures come from FeatureShotsTest (the README pictures' server with the Blender open films);
features/better/only.webp come from ReadmeCardsTest, trimmed.
"""
import os
from PIL import Image, ImageDraw, ImageFilter, ImageFont

HERE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(HERE, "..", "screenshots", "src")
OUT = os.path.join(HERE, "..", "screenshots")
FONT = os.path.join(HERE, "..", "app", "src", "main", "res", "font", "inter.ttf")

WIDTH = 2400          # every picture
EDGE = 30             # left and right, so cards line up with the banners
GAP = 44              # between shots in a row
BELOW = 46            # room for the shadow under a row


def font(size, weight):
    f = ImageFont.truetype(FONT, size)
    try: f.set_variation_by_axes([weight])
    except Exception: pass
    return f


def card(im, radius):
    """A flat shot as a card: rounded corners and a soft shadow, trimmed to it."""
    im = im.convert("RGB")
    pad = 40
    W, H = im.width + 2 * pad, im.height + 2 * pad
    out = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    shadow = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    ImageDraw.Draw(shadow).rounded_rectangle((pad, pad + 12, pad + im.width, pad + 12 + im.height), radius, fill=(0, 0, 0, 105))
    out = Image.alpha_composite(out, shadow.filter(ImageFilter.GaussianBlur(16)))
    mask = Image.new("L", im.size, 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, im.width - 1, im.height - 1), radius, fill=255)
    out.paste(im, (pad, pad), mask)
    return out


def load(name):
    """A part, trimmed to what shows (its shadow included), with how far its visible edge sits inside."""
    path = os.path.join(SRC, name + ".webp")
    im = Image.open(path)
    if name.startswith(("card-", "banner-")):
        im = card(im, radius=int(im.width * (0.012 if name.startswith("banner-") else 0.02)))
    im = im.convert("RGBA")
    return im.crop(im.getchannel("A").point(lambda v: 255 if v > 6 else 0).getbbox())


def pill(title, line, max_w):
    """A caption: bold title · line, white on a dark pill."""
    bold, normal = font(40, 650), font(40, 420)
    sep = "  ·  "
    d = ImageDraw.Draw(Image.new("RGBA", (1, 1)))
    tw = d.textlength(title, font=bold)
    lw = d.textlength(sep + line, font=normal) if line else 0
    w, h = int(min(tw + lw, max_w - 76) + 76), 78
    im = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    g = ImageDraw.Draw(im)
    g.rounded_rectangle((0, 0, w - 1, h - 1), h // 2, fill=(18, 19, 27, 255), outline=(255, 255, 255, 34), width=2)
    g.text((38, h // 2), title, font=bold, fill=(238, 240, 245, 255), anchor="lm")
    if line: g.text((38 + tw, h // 2), sep + line, font=normal, fill=(174, 181, 196, 255), anchor="lm")
    return im


def row(out, parts, max_height=None):
    """[(part, caption title, caption line)] side by side, scaled to one height filling the width."""
    ims = [load(p) for p, _, _ in parts]
    room = WIDTH - 2 * EDGE - GAP * (len(ims) - 1)
    h = room / sum(i.width / i.height for i in ims)
    if max_height: h = min(h, max_height)
    ims = [i.resize((round(i.width * h / i.height), round(h)), Image.LANCZOS) for i in ims]
    used = sum(i.width for i in ims) + GAP * (len(ims) - 1)
    captions = any(t for _, t, _ in parts)
    H = round(h) + (116 if captions else 0) + BELOW
    canvas = Image.new("RGBA", (WIDTH, H), (0, 0, 0, 0))
    x = (WIDTH - used) // 2
    for im, (_, title, line) in zip(ims, parts):
        canvas.alpha_composite(im, (x, 0))
        if title:
            p = pill(title, line, im.width)
            canvas.alpha_composite(p, (x + (im.width - p.width) // 2, round(h) + 26))
        x += im.width + GAP
    canvas.save(os.path.join(OUT, out + ".webp"), "WEBP", quality=88, method=6)
    print(out, canvas.size)


row("row-home", [("card-home", "Home", "your films, big and calm")])
row("row-watch", [("card-film", "Every detail", "4K · HDR · Dolby, at a glance"),
                  ("card-player", "The player", "everything one press away")])
row("row-family", [("card-whos-watching", "Who's watching?", "a profile each, Kids too"),
                   ("card-profile", "Your page", "habits, genres and badges")])
