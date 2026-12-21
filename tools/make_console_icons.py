#!/usr/bin/env python3
"""
The launcher icons of the console themes (Retro mode): the same Game Boy Camera silhouette as tools/make_icon.py
(the Game Boy one is that icon) in each console's colours and style, all our own drawings, no logos or wordmarks.
Color, Advance and Super are pixel art written as vectors (one colour run per path); Advance has twice the pixels
(its screen was sharper). Player isn't pixels: the end of the Player intro (the ring of cubes round the lens) as the lens, a square body below, written as a PNG.

    python3 tools/make_console_icons.py app/src/main/res
"""
import math, os, struct, sys, zlib

def hexc(h): h = h.lstrip("#"); return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4))
def H(h): return hexc(h)
SIZE = 432   # drawn at 432 px = the 108 dp adaptive icon at 4x

# ---- The camera on 18 cells (as tools/make_icon.py), 12 px each, starting 9.5 cells in.
W = GH = 18
g = [[None] * W for _ in range(GH)]
for y in range(6, 18):
    for x in range(3, 14): g[y][x] = "B"
for x, y in ((3, 6), (13, 6), (3, 17), (13, 17)): g[y][x] = None
for x in (4, 5, 11, 12): g[7][x] = "L"
for x in range(4, 13): g[9][x] = "M"
for y in range(10, 14): g[y][5] = "M"; g[y][11] = "M"
for x in range(5, 12): g[14][x] = "M"; g[16][x] = "M"
g[15][5] = "M"; g[15][11] = "M"
BALL = ["..###..", ".#+++#.", "#+*##+#", "#+###+#", "#+###+#", ".#+++#.", "..###.."]
for y, row in enumerate(BALL):
    for x, ch in enumerate(row):
        if ch != ".": g[y][5 + x] = {"#": "O", "+": "R", "*": "S"}[ch]
CELL = 12; SIZE = 432; OX = 9.5 * CELL; OY = 9 * CELL
def hexc(h): h = h.lstrip("#"); return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4))
def mix(a, b, t): return tuple(round(a[i] + (b[i] - a[i]) * t) for i in range(3))
def cell_at(px, py):
    cx = math.floor((px - OX) / CELL); cy = math.floor((py - OY) / CELL)
    return g[cy][cx] if 0 <= cx < W and 0 <= cy < GH else None, cx, cy
def role(cx, cy): return g[cy][cx] if 0 <= cx < W and 0 <= cy < GH else None

# ---- Color: teal camera, dandelion lens ring, a checkered band.
col = {"B": hexc("086060"), "M": hexc("189890"), "L": hexc("F870A0"), "O": hexc("401878"), "R": hexc("F8C838"), "S": hexc("FFFFFF")}
def f_col(px, py):
    r, cx, cy = cell_at(px, py)
    if r: return col[r]
    bx = int((px - CELL / 2) // CELL); by = int((py - CELL / 2) // CELL)
    if by >= 31: return hexc("C0A0E8")
    if by >= 28: return hexc("C0A0E8") if (bx + by) % 2 == 0 else hexc("E4FCF4")
    return hexc("E4FCF4")

# ---- Super: grey camera, black outline, dithered shade, hard shadow, slate frame with a red and a blue line.
sup = {"B": hexc("A8A8B4"), "M": hexc("7C7C8C"), "L": hexc("C8BCD8"), "O": hexc("34343F"), "R": hexc("7860B8"), "S": hexc("FFFFFF")}
def f_sup(px, py):
    bx = int((px - CELL / 2) // CELL); by = int((py - CELL / 2) // CELL)
    if bx < 3 or bx >= 32 or by < 3 or by >= 32:
        if by == 30 and 3 <= bx < 33: pass
        return hexc("34343F")
    # The red and blue lines just under the camera, so round icon shapes keep them.
    if by == 27: return hexc("E02030")
    if by == 28: return hexc("5048E0")
    r, cx, cy = cell_at(px, py)
    if r:
        edge = any(role(cx + dx, cy + dy) is None for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)))
        if r == "B" and edge: return hexc("101010")
        if r == "B" and cx >= 10 and (cx + cy) % 2 == 0: return hexc("7C7C8C")
        if r == "B" and cx >= 12: return hexc("7C7C8C")
        return sup[r]
    if role(math.floor((px - OX) / CELL) - 1, math.floor((py - OY) / CELL) - 1): return hexc("34343F")   # hard shadow
    return hexc("C8BCD8")

# ---- Advance: the camera on 36 cells of 6 px, rounder, with a ramp and a bevel, on finer bands.
N = 432; CS = 6; M = N // CS; AOX, AOY = 19, 18   # the camera's first cell, as on the 18-cell icons
ga = [[None] * 36 for _ in range(36)]
# Body x 6..27, y 12..35, corners rounded off by a 2-cell step.
for y in range(12, 36):
    for x in range(6, 28): ga[y][x] = "B"
for (x, y) in ((6, 12), (7, 12), (6, 13), (27, 12), (26, 12), (27, 13), (6, 35), (7, 35), (6, 34), (27, 35), (26, 35), (27, 34)): ga[y][x] = None
for y in (14, 15):
    for x in (8, 9, 10, 11, 22, 23, 24, 25): ga[y][x] = "L"
for x in range(8, 26): ga[18][x] = "HL"; ga[19][x] = "SH"     # ledge: lit line over a shade line
for y in range(21, 28):
    for x in (10, 23): ga[y][x] = "SH"
    for x in (11, 24): ga[y][x] = "HL"
for x in range(10, 24): ga[29][x] = "SH"; ga[33][x] = "SH"; ga[30][x] = "HL"
for y in range(29, 34): ga[y][10] = "SH"; ga[y][23] = "SH"
# The ball: a circle round (17, 7), radius 7.
for y in range(0, 15):
    for x in range(9, 26):
        d = math.hypot(x + .5 - 17, y + .5 - 7.5)
        if d <= 7.2: ga[y][x] = "O" if d > 5.9 else ("R" if d > 4.4 else ("P" if d > 2.6 else "D"))
for (x, y) in ((14, 4), (15, 4), (14, 5)): ga[y][x] = "S"
ga[5][15] = "S2"
ramp = [H("#5048D0"), H("#463EC0"), H("#3C36B0"), H("#342EA4"), H("#2C2898"), H("#26228C"), H("#201C7C"), H("#1A166C")]
acol = {"L": H("#F0A8C8"), "O": H("#141050"), "R": H("#A8A4E8"), "P": H("#3830A0"), "D": H("#100C40"), "S": H("#FFFFFF"), "S2": H("#C8C4F8")}
def abody(x, y):
    c = ramp[min(7, max(0, (x - 6) * 8 // 22))]
    return c
def arole(x, y): return ga[y][x] if 0 <= x < 36 and 0 <= y < 36 else None
def acellcol(x, y):
    r = arole(x, y)
    if r is None: return None
    if r in ("B", "HL", "SH"):
        edge_top = arole(x, y - 1) is None or arole(x - 1, y) is None
        edge_bot = arole(x, y + 1) is None or arole(x + 1, y) is None
        if edge_top and y >= 12: return H("#8880F0")
        if edge_bot: return H("#100C48")
        if r == "HL": return H("#6C64E4")
        if r == "SH": return H("#181464")
        return abody(x, y)
    return acol[r]
bands = [H("#F0F0FC"), H("#E6E4FA"), H("#DCDAF6"), H("#D2CFF3"), H("#C8C4F0"), H("#BEB9EC"), H("#B4AFE9"), H("#AAA4E6")]
def f_adv(px, py):
    cx, cy = px // CS, py // CS
    inside = lambda a, b: 0 <= a < 36 and 0 <= b < 36
    c = acellcol(cx - AOX, cy - AOY) if inside(cx - AOX, cy - AOY) else None
    if c is None:
        # a soft drop shadow one cell down-right, then the bands
        if inside(cx - AOX - 1, cy - AOY - 1) and acellcol(cx - AOX - 1, cy - AOY - 1) is not None: c = H("#9890D8")
        else: c = bands[min(7, cy * 8 // M)]
    return c

# ---- Player: the intro's last picture, the ring of cubes round a small cube, as the camera's lens, with a plain
# square below it for the body; the intro's own colours (Intro.kt) on its dark indigo screen.
def lerp(a, b, t): return tuple(a[i] + (b[i] - a[i]) * t for i in range(3))
TOP, FACE, SIDE, LENS = H("#C8B8FF"), H("#8068F0"), H("#4430A8"), H("#F0ECFF")
CX, CY, RO, RI = 216, 148, 56, 36      # the ring: outer and inner hexagon (corner up)
def hexpt(r, k, cx=CX, cy=CY): a = math.radians(-90 + 60 * k); return (cx + r * math.cos(a), cy + r * math.sin(a))
def inside(p, poly):
    x, y = p; c = False
    for i in range(len(poly)):
        x1, y1 = poly[i]; x2, y2 = poly[(i + 1) % len(poly)]
        if (y1 > y) != (y2 > y) and x < x1 + (y - y1) * (x2 - x1) / (y2 - y1): c = not c
    return c
# Each side of the ring in the colour of the cube face it shows: top edges lit, left ones the face, right ones the side.
RING = [([hexpt(RO, k), hexpt(RO, k + 1), hexpt(RI, k + 1), hexpt(RI, k)], col) for k, col in enumerate((TOP, SIDE, SIDE, FACE, FACE, TOP))]
def small_cube(cx, cy, r):   # a little cube seen corner-on: top, left, right faces
    c = (cx, cy)
    return [([hexpt(r, 5, cx, cy), hexpt(r, 0, cx, cy), hexpt(r, 1, cx, cy), c], LENS),
            ([hexpt(r, 3, cx, cy), hexpt(r, 4, cx, cy), hexpt(r, 5, cx, cy), c], lerp(LENS, FACE, 0.45)),
            ([hexpt(r, 1, cx, cy), hexpt(r, 2, cx, cy), hexpt(r, 3, cx, cy), c], lerp(LENS, SIDE, 0.55))]
WALL = 10                                      # how far down the hole's floor is
LENS_CUBE = small_cube(CX, CY + WALL // 2, 11)
T_TOP, T_FACE, T_SIDE = H("#9C88F0"), H("#5C44C8"), H("#2E1E80")   # the intro's darker set
BODY = (CX - 76, CY + 38, CX + 76, CY + 170)   # the body: wider than the lens, as on the camera; its top behind the ring
def colour(x, y):
    for poly, col in LENS_CUBE:
        if inside((x, y), poly): return col, 1
    for poly, col in RING:
        if inside((x, y), poly): return col, 1
    if inside((x, y), [hexpt(RI, k) for k in range(6)]):
        # The hole has depth: its floor is the hole moved down, so the walls under its top edges show (lit as the
        # cube's sides facing that way), and its lower edges catch a thin line of light, as in the intro.
        if not inside((x, y), [(px, py + WALL) for px, py in [hexpt(RI, k) for k in range(6)]]):
            return (T_SIDE if x < CX else T_FACE), 1
        if not inside((x, y), [hexpt(RI - 3, k) for k in range(6)]) and y > CY: return lerp(TOP, FACE, 0.4), 1
        return None, 0
    x0, y0, x1, y1 = BODY
    if x0 <= x <= x1 and y0 <= y <= y1:
        if x >= x1 - 12: return T_SIDE, 1                                    # its right side in shade
        if y <= y0 + 10: return T_TOP, 1                                     # its lit top edge
        return T_FACE, 1
    return None, 0

def player_png():
    N = SIZE; SS = 3
    col = [[None] * N for _ in range(N)]; cov = [[0.0] * N for _ in range(N)]
    for y in range(N):
        for x in range(N):
            acc = [0.0, 0.0, 0.0]; n = 0
            for sy in range(SS):
                for sx in range(SS):
                    c, k = colour(x + (sx + .5) / SS, y + (sy + .5) / SS)
                    if k: acc = [acc[i] + c[i] for i in range(3)]; n += 1
            if n: col[y][x] = tuple(v / n for v in acc); cov[y][x] = n / SS / SS
    def blur(m, r):   # box blur, three passes ≈ gaussian
        for _ in range(3):
            m = [[sum(row[max(0, x - r):x + r + 1]) / (2 * r + 1) for x in range(N)] for row in m]
            m = [list(c) for c in zip(*[[sum(colm[max(0, y - r):y + r + 1]) / (2 * r + 1) for y in range(N)] for colm in zip(*m)])]
        return m
    out = bytearray()
    for y in range(N):
        out.append(0)
        for x in range(N):
            c = H("#150D36") if y % 4 >= 2 else H("#1A1040")   # the intro's TV screen, with scan lines
            if col[y][x]: c = lerp(c, col[y][x], cov[y][x])
            out += bytes(max(0, min(255, round(v))) for v in c)
    def chunk(t, d): return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d) & 0xFFFFFFFF)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", N, N, 8, 2, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(bytes(out), 9)) + chunk(b"IEND", b"")

# ---- Writing them out.
def vector(f, cell, offset, note):
    """f(px, py) -> colour, sampled once per cell; cells start at [offset] px. Same colour runs become one path each."""
    units = SIZE // cell
    o = offset / cell
    runs = {}
    for j in range(-1, units + 1):
        y = min(SIZE - 1, max(0, round(offset + j * cell + cell / 2)))
        row = [f(min(SIZE - 1, max(0, round(offset + i * cell + cell / 2))), y) for i in range(-1, units + 1)]
        i = 0
        while i < len(row):
            k = i
            while k < len(row) and row[k] == row[i]: k += 1
            runs.setdefault(row[i], []).append(f"M{i - 1 + o:g},{j + o:g}h{k - i}v1h-{k - i}z")
            i = k
    paths = "\n".join(f'    <path android:fillColor="#{c[0]:02X}{c[1]:02X}{c[2]:02X}" android:pathData="{"".join(d)}"/>' for c, d in runs.items())
    return ('<?xml version="1.0" encoding="utf-8"?>\n<!-- Generated by tools/make_console_icons.py: ' + note + ' -->\n'
            '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            f'    android:width="108dp" android:height="108dp" android:viewportWidth="{units}" android:viewportHeight="{units}">\n' + paths + "\n</vector>\n")

ADAPTIVE = """<?xml version="1.0" encoding="utf-8"?>
<!-- The launcher icon in the {name} theme (tools/make_console_icons.py): the whole picture is the background layer. -->
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_{key}_art" />
    <foreground android:drawable="@drawable/ic_launcher_clear" />{mono}
</adaptive-icon>
"""
MONO = '\n    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />'

if __name__ == "__main__":
    res = sys.argv[1]
    d = os.path.join(res, "drawable"); n = os.path.join(res, "drawable-nodpi")
    os.makedirs(n, exist_ok=True)
    open(os.path.join(d, "ic_launcher_clear.xml"), "w").write('<?xml version="1.0" encoding="utf-8"?>\n<!-- An empty layer: the console icons are all background (tools/make_console_icons.py). -->\n'
        '<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="108dp" android:height="108dp" android:viewportWidth="1" android:viewportHeight="1">\n'
        '    <path android:fillColor="#00000000" android:pathData="M0,0h1v1h-1z"/>\n</vector>\n')
    for key, name, f, cell, off in (("color", "Color", f_col, CELL, CELL / 2), ("super", "Super", f_sup, CELL, CELL / 2), ("advance", "Advance", f_adv, 6, 0)):
        open(os.path.join(d, f"ic_launcher_{key}_art.xml"), "w").write(vector(f, cell, off, f"the {name} theme's camera, our own pixel drawing."))
        open(os.path.join(d, f"ic_launcher_{key}.xml"), "w").write(ADAPTIVE.format(name=name, key=key, mono=MONO))
    open(os.path.join(n, "ic_launcher_player_art.png"), "wb").write(player_png())
    open(os.path.join(d, "ic_launcher_player.xml"), "w").write(ADAPTIVE.format(name="Player", key="player", mono=""))
