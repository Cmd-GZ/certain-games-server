# -*- coding: utf-8 -*-
"""把 64x64 皮肤渲染成等距 3D 预览图（不依赖任何建模库）。"""
import os
from PIL import Image, ImageEnhance

OUT = os.path.dirname(os.path.abspath(__file__))
SKIN = Image.open(os.path.join(OUT, "skin.png")).convert("RGBA")

import math

SCALE = 16
ISO_X = 0.70710678
ELEV = math.radians(24.0)
SIN_E = math.sin(ELEV)
COS_E = math.cos(ELEV)
MARGIN = 24


def proj(x, y, z):
    return ((x - z) * ISO_X, (x + z) * ISO_X * SIN_E - y * COS_E)


_corners = []
for _x in (-7.6, 7.6):
    for _y in (-0.4, 32.4):
        for _z in (-4.6, 4.6):
            _corners.append(proj(_x, _y, _z))
MINX = min(c[0] for c in _corners)
MAXX = max(c[0] for c in _corners)
MINY = min(c[1] for c in _corners)
MAXY = max(c[1] for c in _corners)

W = int((MAXX - MINX) * SCALE) + MARGIN * 2
H = int((MAXY - MINY) * SCALE) + MARGIN * 2


def S(p):
    return ((p[0] - MINX) * SCALE + MARGIN, (p[1] - MINY) * SCALE + MARGIN)


def tex(spec):
    u0, v0, w, h = spec
    return SKIN.crop((u0, v0, u0 + w, v0 + h))


def warp(canvas, t, pts, bright=1.0):
    ox, oy = pts[0]
    ux, uy = pts[1][0] - ox, pts[1][1] - oy
    vx, vy = pts[3][0] - ox, pts[3][1] - oy
    tw, th = t.size
    a1, a2 = ux / tw, vx / th
    b1, b2 = uy / tw, vy / th
    det = a1 * b2 - a2 * b1
    if abs(det) < 1e-9:
        return
    ia, ib = b2 / det, -a2 / det
    ic, ie = -b1 / det, a1 / det
    data = (ia, ib, -ia * ox - ib * oy, ic, ie, -ic * ox - ie * oy)
    warped = t.transform(canvas.size, Image.AFFINE, data, resample=Image.NEAREST)
    if bright != 1.0:
        warped = ImageEnhance.Brightness(warped).enhance(bright)
    canvas.alpha_composite(warped)


FRONT_LIGHT = 1.0
SIDE_LIGHT = 0.78
TOP_LIGHT = 1.14


def draw_box(canvas, box, front=None, side=None, top=None, back_view=False):
    x0, x1, y0, y1, z0, z1 = box
    if back_view:
        x0, x1 = -x1, -x0
        z0, z1 = -z1, -z0
    if front:
        warp(canvas, tex(front), [
            S(proj(x0, y1, z1)), S(proj(x1, y1, z1)),
            S(proj(x1, y0, z1)), S(proj(x0, y0, z1))], FRONT_LIGHT)
    if side:
        warp(canvas, tex(side), [
            S(proj(x1, y1, z1)), S(proj(x1, y1, z0)),
            S(proj(x1, y0, z0)), S(proj(x1, y0, z1))], SIDE_LIGHT)
    if top:
        warp(canvas, tex(top), [
            S(proj(x0, y1, z0)), S(proj(x1, y1, z0)),
            S(proj(x1, y1, z1)), S(proj(x0, y1, z1))], TOP_LIGHT)


PARTS = {
    # key: (box, front, side, top)
    "leg_r":      ((-4, 0, 0, 12, -2, 2),      (4, 20, 4, 12), (8, 20, 4, 12), None),
    "leg_r_ov":   ((-4.25, 0.25, -0.25, 12.25, -2.25, 2.25), (4, 36, 4, 12), (8, 36, 4, 12), None),
    "leg_l":      ((0, 4, 0, 12, -2, 2),       (20, 52, 4, 12), (24, 52, 4, 12), None),
    "leg_l_ov":   ((-0.25, 4.25, -0.25, 12.25, -2.25, 2.25), (4, 52, 4, 12), (8, 52, 4, 12), None),
    "arm_r":      ((-7, -4, 12, 24, -2, 2),    (44, 20, 3, 12), (48, 20, 4, 12), (44, 16, 4, 4)),
    "arm_r_ov":   ((-7.25, -3.75, 11.75, 24.25, -2.25, 2.25), (44, 36, 3, 12), (48, 36, 4, 12), (44, 32, 4, 4)),
    "body":       ((-4, 4, 12, 24, -2, 2),     (20, 20, 8, 12), (28, 20, 4, 12), None),
    "body_ov":    ((-4.25, 4.25, 11.75, 24.25, -2.25, 2.25), (20, 36, 8, 12), (28, 36, 4, 12), None),
    "arm_l":      ((4, 7, 12, 24, -2, 2),      (36, 52, 3, 12), (40, 52, 4, 12), (36, 48, 4, 4)),
    "arm_l_ov":   ((3.75, 7.25, 11.75, 24.25, -2.25, 2.25), (52, 52, 3, 12), (56, 52, 4, 12), (52, 48, 4, 4)),
    "head":       ((-4, 4, 24, 32, -4, 4),     (8, 8, 8, 8),   (16, 8, 8, 8), (8, 0, 8, 8)),
    "head_ov":    ((-4.25, 4.25, 23.75, 32.25, -4.25, 4.25), (40, 8, 8, 8), (48, 8, 8, 8), (40, 0, 8, 8)),
}

BACK_FACE = {
    "leg_r":      ((12, 20, 4, 12), (0, 20, 4, 12), None),
    "leg_r_ov":   ((12, 36, 4, 12), (0, 36, 4, 12), None),
    "leg_l":      ((28, 52, 4, 12), (16, 52, 4, 12), None),
    "leg_l_ov":   ((12, 52, 4, 12), (0, 52, 4, 12), None),
    "arm_r":      ((52, 20, 3, 12), (40, 20, 4, 12), (44, 16, 4, 4)),
    "arm_r_ov":   ((52, 36, 3, 12), (40, 36, 4, 12), (44, 32, 4, 4)),
    "body":       ((32, 20, 8, 12), (16, 20, 4, 12), None),
    "body_ov":    ((32, 36, 8, 12), (16, 36, 4, 12), None),
    "arm_l":      ((44, 52, 3, 12), (32, 52, 4, 12), (36, 48, 4, 4)),
    "arm_l_ov":   ((60, 52, 3, 12), (48, 52, 4, 12), (52, 48, 4, 4)),
    "head":       ((24, 8, 8, 8),   (0, 8, 8, 8),   (8, 0, 8, 8)),
    "head_ov":    ((56, 8, 8, 8),   (32, 8, 8, 8),  (40, 0, 8, 8)),
}

ORDER = ["leg_r", "leg_r_ov", "leg_l", "leg_l_ov",
         "arm_r", "arm_r_ov", "body", "body_ov",
         "arm_l", "arm_l_ov", "head", "head_ov"]


def render(back_view=False):
    canvas = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    for key in ORDER:
        box, front, side, top = PARTS[key]
        if back_view:
            front, side, top = BACK_FACE[key]
        draw_box(canvas, box, front, side, top, back_view)
    return canvas


def background():
    bg = Image.new("RGBA", (W, H), (0, 0, 0, 255))
    for y in range(H):
        k = y / max(1, H - 1)
        c = (int(24 + 34 * k), int(28 + 38 * k), int(40 + 44 * k), 255)
        for x in range(W):
            bg.putpixel((x, y), c)
    return bg


def compose(view, name):
    bg = background()
    shadow = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    from PIL import ImageDraw
    d = ImageDraw.Draw(shadow)
    fy = int((0 - MINY) * SCALE + MARGIN)
    for k, a in ((1.0, 40), (0.72, 40), (0.45, 40)):
        rx, ry = int(78 * k), int(16 * k)
        d.ellipse([W // 2 - rx, fy - ry, W // 2 + rx, fy + ry], fill=(10, 12, 20, a))
    bg.alpha_composite(shadow)
    bg.alpha_composite(view)
    bg.convert("RGB").save(os.path.join(OUT, name))


front = render(False)
back = render(True)
compose(front, "iso_front.png")
compose(back, "iso_back.png")

gap = 40
both = Image.new("RGB", (W * 2 + gap, H), (22, 26, 36))
both.paste(compose_tmp := Image.open(os.path.join(OUT, "iso_front.png")), (0, 0))
both.paste(Image.open(os.path.join(OUT, "iso_back.png")), (W + gap, 0))
both.save(os.path.join(OUT, "preview_iso.png"))
print("iso ok", W, H)
