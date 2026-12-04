# -*- coding: utf-8 -*-
"""生成 64x64 Minecraft 皮肤（1.8 格式，Alex 纤细手臂）——二次元风格。"""
import os
import shutil
import time
from PIL import Image

OUT = os.path.dirname(os.path.abspath(__file__))

# ---------------------------------------------------------------- 调色板
SKIN      = (255, 228, 217)
SKIN_LT   = (255, 241, 233)
SKIN_SH   = (240, 200, 190)
BLUSH     = (255, 205, 205)
MOUTH     = (242, 178, 178)

BROW      = (66, 70, 100)
BROW_LT   = (98, 102, 138)
EYE_W     = (242, 255, 255)

LASH      = (44, 54, 86)
IRIS      = (48, 208, 220)
IRIS_DK   = (20, 138, 178)
IRIS_LT   = (198, 254, 250)

WHITE     = (255, 251, 238)
WHITE_L   = (255, 254, 248)
WHITE_SH  = (223, 219, 236)      # 冷紫灰阴影
WHITE_BL  = (200, 202, 234)

NAVY      = (40, 46, 138)
NAVY_LT   = (70, 84, 190)
NAVY_DK   = (18, 20, 66)

GOLD      = (250, 192, 36)
GOLD_LT   = (255, 228, 112)

CORAL     = (255, 148, 152)
PINK      = (255, 190, 205)

SHOE      = (26, 24, 38)
SHOE_LT   = (62, 58, 86)
SOLE      = (110, 74, 52)

SOCK      = (255, 252, 240)
SOCK_SH   = (223, 219, 236)

HAT_W     = (250, 252, 255)
HAT_LT    = (255, 254, 250)
HAT_SH    = (208, 212, 232)

HAIR_STOPS = [
    (0.00, (58, 122, 138)),      # 发梢最深
    (0.25, (76, 154, 168)),
    (0.50, (95, 178, 190)),      # 角色主色 #5FB2BE ≈ #5BAEBB
    (0.72, (124, 204, 212)),
    (0.88, (156, 224, 228)),
    (1.00, (196, 240, 242)),     # 头顶最亮
]


def grad(stops, t):
    t = max(0.0, min(1.0, t))
    for i in range(len(stops) - 1):
        t0, c0 = stops[i]
        t1, c1 = stops[i + 1]
        if t0 <= t <= t1:
            k = (t - t0) / (t1 - t0) if t1 > t0 else 0.0
            return tuple(c0[j] + (c1[j] - c0[j]) * k for j in range(3))
    return stops[-1][1]


def _hash(x, y, s):
    n = (x * 374761393 + y * 668265263 + s * 2246822519) & 0xFFFFFFFF
    n = ((n ^ (n >> 13)) * 1274126177) & 0xFFFFFFFF
    return ((n ^ (n >> 16)) & 0xFFFFFF) / 0xFFFFFF


def smooth_hair(u, v, t0, tstep, boost=1.0, shine=0.0, tip=False, grain=13.0):
    # 头后与背部共用的连续渐变：纵向 t，横向中间亮两侧暗，再叠细颗粒
    cx = (u - 3.5) / 3.5
    t = t0 + v * tstep + 0.02 * cx
    c = list(grad(HAIR_STOPS, max(0.0, min(1.0, t))))
    k = (1.06 - 0.13 * cx * cx) * boost
    if shine > 0:
        c = [x * (1 - shine) + 255 * shine for x in c]
    if tip:
        k *= 0.84
    if grain:
        g = (_hash(u, v, 7) - 0.5) * grain + (_hash(u // 2, v, 11) - 0.5) * grain * 0.6
        c = [x + g for x in c]
    return tuple(min(255, max(0, int(x * k))) for x in c)


def hair_color(x, y, t, seed=0, shine=0.0):
    c = list(grad(HAIR_STOPS, t))
    colv = _hash(x // 2, 0, seed + 31)          # 两像素一束的发丝
    if colv > 0.86:                              # 淡紫挑染
        c = [c[i] * 0.55 + (160, 170, 240)[i] * 0.45 for i in range(3)]
    elif colv > 0.62:                            # 亮发束
        c = [min(255, v * 1.12) for v in c]
    elif colv < 0.30:                            # 暗发束
        c = [v * 0.88 for v in c]
    if shine > 0:                                # 动漫发型的高光带
        c = [v * (1 - shine) + 255 * shine for v in c]
    n = (_hash(x, y, seed) - 0.5) * 8
    return tuple(int(max(0, min(255, v + n))) for v in c)


# ---------------------------------------------------------------- 画布
S = 64
img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
P = img.load()


def sp(x, y, c):
    if 0 <= x < S and 0 <= y < S and c is not None:
        P[x, y] = (c[0], c[1], c[2], 255)


def face(x0, y0, w, h, fn):
    for v in range(h):
        for u in range(w):
            sp(x0 + u, y0 + v, fn(u, v))


# ---------------------------------------------------------------- 头部（基础层：头发 + 脸）
def head_front(u, v):
    ht = 0.78 - v * 0.013                 # 头顶最亮，往下略深
    if v <= 1:
        return smooth_hair(u, v, ht, 0.0, shine=0.30 if v == 1 else 0.0)
    if v == 2:
        if u == 4:
            return SKIN_LT
        if u == 3:
            return smooth_hair(u, v, ht - 0.01, 0.0, shine=0.22)   # 中间这缕的起点
        return smooth_hair(u, v, ht, 0.0, shine=0.15)
    if v == 3:
        if u in (0, 7):
            return smooth_hair(u, v, ht, 0.0)
        if u == 3:
            return smooth_hair(u, v, ht - 0.01, 0.0, shine=0.20)
        return SKIN
    if v == 4:                       # 眉毛
        if u in (0, 7):
            return smooth_hair(u, v, ht, 0.0)
        if u == 3:
            return smooth_hair(u, v, ht - 0.01, 0.0, shine=0.15)
        return {1: BROW_LT, 2: BROW, 5: BROW, 6: BROW_LT}.get(u, SKIN)
    if v == 5:                       # 眼上排：外侧眼白 + 内侧瞳孔
        if u in (0, 7):
            return smooth_hair(u, v, ht, 0.0)
        if u == 3:
            return smooth_hair(u, v, ht - 0.01, 0.0)
        return {1: EYE_W, 2: IRIS, 5: IRIS, 6: EYE_W}.get(u, SKIN)
    if v == 6:                       # 眼下排
        if u in (0, 7):
            return smooth_hair(u, v, ht, 0.0)
        return {1: EYE_W, 2: IRIS_DK, 5: IRIS_DK, 6: EYE_W}.get(u, SKIN)
    if v == 7:                       # 腮红，不画嘴
        if u in (0, 7):
            return smooth_hair(u, v, ht, 0.0)
        return {1: BLUSH, 6: BLUSH}.get(u, SKIN_LT)


def head_top(u, v):
    dx, dy = u - 3.5, v - 3.5
    d = (dx * dx + dy * dy) ** 0.5
    return smooth_hair(u, v, 0.80 - d / 26.0, 0.0, shine=0.26 if 1.5 < d < 2.8 else 0.0)


def head_left_side(u, v):            # (0,8)-(7,15)
    return smooth_hair(7 - u, v, 0.77, -0.013)


def head_right_side(u, v):           # (16,8)-(23,15)
    return smooth_hair(u, v, 0.77, -0.013)


def head_back(u, v):
    return smooth_hair(u, v, 0.78, -0.015)              # v=7 时 0.86，接背部


face(8, 8, 8, 8, head_front)
face(8, 0, 8, 8, head_top)
face(16, 0, 8, 8, lambda u, v: SKIN_LT)
face(0, 8, 8, 8, head_left_side)
face(16, 8, 8, 8, head_right_side)
face(24, 8, 8, 8, head_back)


# ---------------------------------------------------------------- 帽子 + 发量（外层，不规则蕾丝边）
def hat_top(u, v):
    # v=7 朝前、v=0 朝后；前沿整排留空，露出前额发顶
    if v == 7:
        return None
    if v == 6:
        return HAT_W if u <= 4 else None          # 前沿左低右高 → 斜戴
    if u in (0, 7) or v == 0:
        return None if (u * 3 + v * 5) % 4 == 0 else HAT_W
    dx, dy = u - 3.5, v - 2.8
    d = (dx * dx + dy * dy) ** 0.5
    if 1.2 < d < 2.6 and (u + v) % 2 == 0:
        return HAT_SH
    return HAT_W


FRONT_HAIR = [".######.", "##.##.##", "###..###", "##....##", "#......#", "#......."]


def hat_front(u, v):
    if v >= len(FRONT_HAIR) or FRONT_HAIR[v][u] != '#':
        return None
    shine = {0: 0.32, 1: 0.16, 2: 0.06}.get(v, 0.0)
    return smooth_hair(u, v, 0.78 - min(v, 3) * 0.012, 0.0, shine=shine)


SIDE_HAIR = ["##.##.##", "##.##.##", "##.#..#.", "##.#....", "#.......", "#......."]


def hat_side(u, v, mirror=False):
    rows = 2 if mirror else 1                 # 一侧多压一行 → 斜戴
    x = (7 - u) if mirror else u              # x=0 是后沿
    if v == 0:
        return None if x == 7 else HAT_W
    if v == 1 and x <= 3:
        return HAT_W                          # 靠后一侧帽檐加厚
    if v < rows:
        return HAT_W
    if v == rows:
        return HAT_W if x in (0, 1, 4, 6) else None
    k = v - rows - 1
    if k >= len(SIDE_HAIR) or SIDE_HAIR[k][x] != '#':
        return None                           # 斜化缺口，露出底层头发
    return smooth_hair(x, v, 0.77, -0.013, boost=1.06)


def hat_back(u, v):
    if v == 0:
        return HAT_W
    if v == 1:
        return HAT_W if u in (0, 1, 3, 5, 7) else HAT_SH
    if v == 2:
        return HAT_W
    if v == 3:
        return HAT_W
    if v == 4:
        return HAT_W if u in (0, 2, 4, 6) else None
    if u in (2, 5):
        return None                                  # 露出底层头发，做层次
    return smooth_hair(u, v, 0.78, -0.015, boost=1.06)     # v=7 时 0.86，接背部


face(40, 0, 8, 8, hat_top)
face(48, 0, 8, 8, lambda u, v: None)
face(32, 8, 8, 8, lambda u, v: hat_side(u, v, False))
face(40, 8, 8, 8, hat_front)
face(48, 8, 8, 8, lambda u, v: hat_side(u, v, True))
face(56, 8, 8, 8, hat_back)


# ---------------------------------------------------------------- 身体
def body_front(u, v):
    # 两侧垂下的长发：左右长度不同、宽窄不一
    if u == 0 and v <= 10:
        shine = 0.3 if v == 1 else 0.0
        return smooth_hair(u, v, 0.69, -0.030, shine=shine)
    if u == 1 and v in (0, 1, 2, 6, 7, 9, 10):        # 加粗的发束段
        return smooth_hair(u, v, 0.70, -0.030)
    if u == 7 and v <= 11:
        shine = 0.3 if v == 1 else 0.0
        return smooth_hair(u, v, 0.69, -0.030, shine=shine)
    if u == 6 and v in (1, 2, 3, 5, 8, 9):
        return smooth_hair(u, v, 0.70, -0.030)
    if v == 0:
        return WHITE_BL if u % 2 == 0 else WHITE
    if v == 1:
        return CORAL if u in (3, 4) else WHITE
    if v == 2:
        if u in (3, 4):
            return CORAL
        if u in (2, 5):
            return PINK
        return NAVY
    if v == 3:
        return WHITE_L if u in (2, 5) else NAVY
    if v == 4:
        return NAVY if u in (1, 6) else WHITE
    if v == 5:
        return WHITE if u in (3, 4) else NAVY
    if v == 6:
        return WHITE
    if v in (7, 8):
        return WHITE_SH if u in (1, 6) else WHITE
    return WHITE


BACK_END = [11, 10, 11, 11, 11, 9, 11, 10]    # 底层长发基本到腰、略有错落


def back_hair_color(u, v, boost=1.0, tip=False):
    return smooth_hair(u, v, 0.67, -0.036, boost=boost, tip=tip, grain=20)


def body_back(u, v):
    if v <= BACK_END[u]:
        return back_hair_color(u, v)
    if v <= 7:                       # 发束之间露出裙背
        return WHITE
    if v == 8:
        return NAVY_LT if u in (3, 4) else WHITE
    if v == 9:
        return WHITE_SH if u in (0, 7) else (WHITE_SH if u % 2 == 1 else WHITE_BL)
    return NAVY if u % 2 == 0 else NAVY_LT


def body_left(u, v):
    if v <= 3:
        return HAT_LT if u >= 2 else WHITE
    if v == 4:
        return WHITE
    if v == 5:
        return NAVY
    if v <= 8:
        return WHITE_SH if u >= 2 else WHITE
    if v == 9:
        return WHITE_BL
    if v == 10:
        return NAVY
    return NAVY_DK


def body_right(u, v):
    if v <= 3:
        return HAT_LT if u <= 1 else WHITE
    if v == 4:
        return WHITE
    if v == 5:
        return NAVY
    if v <= 8:
        return WHITE_SH if u <= 1 else WHITE
    if v == 9:
        return WHITE_BL
    if v == 10:
        return NAVY
    return NAVY_DK


face(20, 20, 8, 12, body_front)
face(16, 20, 4, 12, body_left)
face(28, 20, 4, 12, body_right)
face(32, 20, 8, 12, body_back)
face(20, 16, 8, 4, lambda u, v: WHITE)
face(28, 16, 8, 4, lambda u, v: WHITE_SH)


def body_overlay_front(u, v):
    if (v == 9 and u in (0, 1, 6, 7)) or (v == 10 and u in (0, 1, 7))             or (v == 11 and u in (1, 7)):
        return smooth_hair(u, v, 0.69, -0.030)      # 围裙外侧加长的垂发
    if v >= 9:
        return WHITE
    return None


OV_END = [5, 8, 3, 7, 4, 9, 6, 8]        # 外层短发的长度，长短不一


def body_overlay_back(u, v):
    if v <= OV_END[u]:
        return back_hair_color(u, v, boost=1.09, tip=(v == OV_END[u]))
    return None


def body_overlay_side(u, v):
    if v == 9:
        return WHITE_BL
    if v >= 10:
        return NAVY if u % 2 == 0 else NAVY_LT
    return None


face(20, 36, 8, 12, body_overlay_front)
face(16, 36, 4, 12, body_overlay_side)
face(28, 36, 4, 12, body_overlay_side)
face(32, 36, 8, 12, body_overlay_back)
face(20, 32, 8, 4, lambda u, v: None)
face(28, 32, 8, 4, lambda u, v: None)


# ---------------------------------------------------------------- 手臂（纤细）
ARM_ROWS = [WHITE, WHITE, NAVY, SKIN, SKIN, SKIN,
            None, GOLD, WHITE, WHITE, WHITE, WHITE_SH]


def paint_arm(x0, y0, front_x):
    for v in range(12):
        for col in range(x0, x0 + 16):
            if v == 6:                            # 手套蕾丝翻边
                c = HAT_LT if col % 2 == 0 else WHITE_BL
            else:
                base = ARM_ROWS[v]
                c = base
                if base in (WHITE, WHITE_L) and not (front_x <= col <= front_x + 2):
                    c = WHITE_SH
            sp(col, y0 + v, c)
    for v in range(y0 - 4, y0):
        for col in range(x0, x0 + 16):
            sp(col, v, WHITE)


paint_arm(40, 20, 44)
paint_arm(32, 52, 36)


def arm_overlay_front(u, v):
    return WHITE if v <= 1 else None


def arm_overlay_side(u, v):
    return WHITE if v <= 1 else None


def arm_hair_side(u, v):
    # 长发披到手臂外侧：越往下越收
    if v == 0:
        return smooth_hair(u, v + 4, 0.79, 0.0, boost=1.04)
    if v == 1:
        return smooth_hair(u, v + 4, 0.78, 0.0, boost=1.04)
    if v == 2:
        return smooth_hair(u, v + 4, 0.77, 0.0, boost=1.04) if u in (0, 1, 3) else None
    if v == 3:
        return smooth_hair(u, v + 4, 0.76, 0.0, boost=1.04) if u == 0 else None
    return None


face(44, 36, 4, 12, arm_overlay_front)
face(40, 36, 4, 12, arm_hair_side)          # 右臂外侧：披发
face(48, 36, 4, 12, arm_overlay_side)
face(52, 36, 4, 12, arm_overlay_side)
face(44, 32, 4, 4, lambda u, v: WHITE)
face(48, 32, 4, 4, lambda u, v: None)

face(52, 52, 4, 12, arm_overlay_front)
face(48, 52, 4, 12, arm_overlay_side)
face(56, 52, 4, 12, arm_hair_side)          # 左臂外侧：披发
face(60, 52, 4, 12, arm_overlay_side)
face(52, 48, 4, 4, lambda u, v: WHITE)
face(56, 48, 4, 4, lambda u, v: None)


# ---------------------------------------------------------------- 腿（百褶裙 + 白围裙外层）
def pleat(u):
    return NAVY if u % 2 == 0 else NAVY_LT


def leg_front(u, v):
    if v <= 3:
        return pleat(u)                          # 竖条裙褶
    if v == 4:
        return GOLD if u % 2 == 0 else NAVY_DK   # 金色波浪裙摆
    if v <= 6:
        return SKIN_SH if u in (0, 3) else SKIN  # 裙下露出的小腿皮肤
    if v == 7:
        return HAT_LT if u % 2 == 0 else WHITE_BL
    if v <= 9:
        return SOCK_SH if u in (0, 3) else SOCK
    if v == 10:
        return SHOE_LT
    return SHOE


def leg_side(u, v):
    if v <= 3:
        return pleat(u)
    if v == 4:
        return GOLD if u % 2 == 1 else NAVY_DK
    if v <= 6:
        return SKIN_SH if u in (0, 3) else SKIN
    if v == 7:
        return HAT_LT if u % 2 == 0 else WHITE_BL
    if v <= 9:
        return SOCK_SH if u in (0, 3) else SOCK
    if v == 10:
        return SHOE_LT
    return SHOE


# 腿后垂发：每列长度和明暗都不同，做出水平差异
LEG_R = ((1, 0, 2, 2), (1.03, 1.12, 0.92, 1.07))   # 右腿后（u=3 在外侧）
LEG_L = ((2, 2, 0, 1), (0.95, 1.06, 1.02, 0.90))   # 左腿后（u=0 在外侧）


def leg_hair_tip(u, v, ends, tones, boost=1.0):
    if v > ends[u]:
        return None
    c = back_hair_color(u, v + 12, boost)
    return tuple(min(255, int(x * tones[u])) for x in c)


def leg_back(u, v, ends=LEG_R[0], tones=LEG_R[1]):
    tip = leg_hair_tip(u, v, ends, tones)
    if tip:
        return tip
    if v <= 4:
        return leg_front(u, v)
    if v <= 6:
        return SKIN_SH if u in (0, 3) else SKIN
    if v == 7:
        return HAT_LT if u % 2 == 1 else WHITE_BL
    if v <= 9:
        return SOCK_SH if u in (0, 3) else SOCK
    if v == 10:
        return SHOE_LT
    return SOLE if u in (0, 2) else SHOE


face(4, 20, 4, 12, leg_front)
face(0, 20, 4, 12, leg_side)
face(8, 20, 4, 12, leg_side)
face(12, 20, 4, 12, lambda u, v: leg_back(u, v, *LEG_R))
face(4, 16, 4, 4, lambda u, v: NAVY)
face(8, 16, 4, 4, lambda u, v: SHOE)

face(20, 52, 4, 12, leg_front)
face(16, 52, 4, 12, leg_side)
face(24, 52, 4, 12, leg_side)
face(28, 52, 4, 12, lambda u, v: leg_back(u, v, *LEG_L))
face(20, 48, 4, 4, lambda u, v: NAVY)
face(24, 48, 4, 4, lambda u, v: SHOE)


# 腿外层：正面白围裙罩在裙子上，侧面/后面是外扩的裙褶
def leg_ov_front(u, v, outer):
    if v <= 1 and u == outer:                         # 垂到腿上的发梢
        return hair_color(u, v + 20, 0.78 + v * 0.02, 51)
    if v == 0:
        return WHITE
    if v == 1:
        return WHITE_SH if u % 2 == 0 else WHITE_BL   # 围裙蕾丝下摆
    return None


def leg_ov_side(u, v):
    if v <= 3:
        return NAVY_LT if u % 2 == 0 else NAVY
    if v == 4:
        return GOLD if u % 2 == 1 else NAVY_DK
    return None


face(4, 36, 4, 12, lambda u, v: leg_ov_front(u, v, 0))
face(0, 36, 4, 12, leg_ov_side)
face(8, 36, 4, 12, leg_ov_side)
face(12, 36, 4, 12, lambda u, v: leg_hair_tip(u, v, *LEG_R, boost=1.07) or leg_ov_side(u, v))
face(4, 32, 4, 4, lambda u, v: NAVY)

face(4, 52, 4, 12, lambda u, v: leg_ov_front(u, v, 3))
face(0, 52, 4, 12, leg_ov_side)
face(8, 52, 4, 12, leg_ov_side)
face(12, 52, 4, 12, lambda u, v: leg_hair_tip(u, v, *LEG_L, boost=1.07) or leg_ov_side(u, v))
face(4, 48, 4, 4, lambda u, v: NAVY)


# ---------------------------------------------------------------- 输出
skin_path = os.path.join(OUT, "skin.png")

# 覆盖前先备份旧文件，永远不丢上一版（保留最近 20 份）
if os.path.exists(skin_path):
    bak_dir = os.path.join(OUT, "备份")
    os.makedirs(bak_dir, exist_ok=True)
    stamp = time.strftime("%Y%m%d_%H%M%S")
    shutil.copy2(skin_path, os.path.join(bak_dir, "skin_%s.png" % stamp))
    olds = sorted(f for f in os.listdir(bak_dir) if f.startswith("skin_") and f.endswith(".png"))
    for f in olds[:-20]:
        os.remove(os.path.join(bak_dir, f))
    print("backup ->", os.path.join("备份", "skin_%s.png" % stamp))

img.save(skin_path)


def crop(x0, y0, w, h):
    return img.crop((x0, y0, x0 + w, y0 + h))


def build_view(view):
    W, H = 14, 32
    canvas = Image.new("RGBA", (W, H), (0, 0, 0, 0))

    def put(im, x, y):
        canvas.alpha_composite(im, (x, y))

    if view == "front":
        put(crop(8, 8, 8, 8), 3, 0)
        put(crop(40, 8, 8, 8), 3, 0)
        put(crop(20, 20, 8, 12), 3, 8)
        put(crop(20, 36, 8, 12), 3, 8)
        put(crop(44, 20, 3, 12), 0, 8)
        put(crop(44, 36, 3, 12), 0, 8)
        put(crop(36, 52, 3, 12), 11, 8)
        put(crop(52, 52, 3, 12), 11, 8)
        put(crop(4, 20, 4, 12), 3, 20)
        put(crop(4, 36, 4, 12), 3, 20)
        put(crop(20, 52, 4, 12), 7, 20)
        put(crop(4, 52, 4, 12), 7, 20)
    else:
        put(crop(24, 8, 8, 8), 3, 0)
        put(crop(56, 8, 8, 8), 3, 0)
        put(crop(32, 20, 8, 12), 3, 8)
        put(crop(32, 36, 8, 12), 3, 8)
        put(crop(52, 20, 3, 12), 11, 8)
        put(crop(52, 36, 3, 12), 11, 8)
        put(crop(44, 52, 3, 12), 0, 8)
        put(crop(60, 52, 3, 12), 0, 8)
        put(crop(12, 20, 4, 12), 7, 20)
        put(crop(12, 36, 4, 12), 7, 20)
        put(crop(28, 52, 4, 12), 3, 20)
        put(crop(12, 52, 4, 12), 3, 20)
    return canvas


SCALE = 14
front = build_view("front").resize((14 * SCALE, 32 * SCALE), Image.NEAREST)
back = build_view("back").resize((14 * SCALE, 32 * SCALE), Image.NEAREST)
front.save(os.path.join(OUT, "preview_front.png"))
back.save(os.path.join(OUT, "preview_back.png"))

pad, gap = 40, 48
W = pad * 2 + front.width * 2 + gap
H = pad * 2 + front.height

bg = Image.new("RGBA", (W, H), (30, 34, 46, 255))
for y in range(H):
    k = y / H
    row = (int(30 + 28 * k), int(34 + 32 * k), int(46 + 40 * k), 255)
    for x in range(W):
        bg.putpixel((x, y), row)

bg.alpha_composite(front, (pad, pad))
bg.alpha_composite(back, (pad + front.width + gap, pad))
bg.convert("RGB").save(os.path.join(OUT, "preview.png"))
print("done:", skin_path)
