"""Builds app/src/main/res/font/pixel5x7.ttf from the glyphs in PixelFont.kt (no dependencies).

One font pixel = 125 font units; the em is 8 pixels (7 for the letters + 1 below), advance 6 pixels.
Lowercase letters map to the uppercase glyphs. Run: python3 tools/make_pixel_font.py

With --bold it builds pixel5x7_bold.ttf: every pixel doubled one step to the right (bitmap-font bold, so it stays
on the same pixel grid; Android's fake bold would smear it), 6 pixels wide, advance 7.
"""
import re, struct, sys, time
from pathlib import Path

root = Path(__file__).resolve().parent.parent
src = (root / "app/src/main/java/dev/vibribbonee/camdump/PixelFont.kt").read_text("utf-8")
glyphs = {}
for m in re.finditer(r"'(\\?.)' to \"([.# ]+)\"", src):
    ch = m.group(1).replace("\\'", "'")
    rows = m.group(2).split(" ")
    glyphs[ch] = rows

BOLD = "--bold" in sys.argv
U, EM, ASC, DESC = 125, 1000, 875, 125
WIDTH = 6 if BOLD else 5
ADV = (WIDTH + 1) * U

def embolden(rows):
    """Each row one pixel wider, every pixel also set one step to its right."""
    return ["".join("#" if (c < 5 and row[c] == "#") or (c > 0 and row[c - 1] == "#") else "." for c in range(6)) for row in rows]

def contours(rows):
    out = []
    for r, row in enumerate(rows):
        c = 0
        while c < len(row):
            if row[c] == "#":
                s = c
                while c < len(row) and row[c] == "#": c += 1
                x0, x1 = s * U, c * U
                y1 = (7 - r) * U; y0 = y1 - U
                out.append([(x0, y0), (x0, y1), (x1, y1), (x1, y0)])  # clockwise
            else:
                c += 1
    return out

order = [".notdef", " "] + sorted(k for k in glyphs)
cps = {}  # codepoint -> glyph index
cps[0x20] = 1
for i, ch in enumerate(order[2:], start=2):
    cps[ord(ch)] = i
    if ch.isalpha() and ch.isupper(): cps[ord(ch.lower())] = i

glyf = b""; loca = [0]; hmtx = b""; maxpts = maxcont = 0
for name in order:
    if name == ".notdef":
        cs = [[(U, 0), (U, 7 * U), ((WIDTH - 1) * U, 7 * U), ((WIDTH - 1) * U, 0)]]
    elif name == " ":
        cs = []
    else:
        cs = contours(embolden(glyphs[name]) if BOLD else glyphs[name])
    if cs:
        pts = [p for c in cs for p in c]
        xs = [p[0] for p in pts]; ys = [p[1] for p in pts]
        g = struct.pack(">hhhhh", len(cs), min(xs), min(ys), max(xs), max(ys))
        end = -1
        for c in cs:
            end += len(c); g += struct.pack(">H", end)
        g += struct.pack(">H", 0)  # no instructions
        g += bytes([0x01] * len(pts))  # on-curve, 16-bit x/y deltas
        px = py = 0
        xd = b""; yd = b""
        for (x, y) in pts:
            xd += struct.pack(">h", x - px); yd += struct.pack(">h", y - py); px, py = x, y
        g += xd + yd
        if len(g) % 4: g += b"\0" * (4 - len(g) % 4)
        maxpts = max(maxpts, len(pts)); maxcont = max(maxcont, len(cs))
        lsb = min(xs)
    else:
        g = b""; lsb = 0
    glyf += g; loca.append(len(glyf))
    hmtx += struct.pack(">Hh", ADV, lsb)

n = len(order)
loca_b = b"".join(struct.pack(">I", o) for o in loca)

# cmap format 4
keys = sorted(cps)
segs = []
for k in keys:
    if segs and k == segs[-1][1] + 1 and cps[k] == cps[segs[-1][1]] + 1:
        segs[-1][1] = k
    else:
        segs.append([k, k])
segs.append([0xFFFF, 0xFFFF])
sc = len(segs)
ends = b"".join(struct.pack(">H", e) for s, e in segs)
starts = b"".join(struct.pack(">H", s) for s, e in segs)
def delta(s):
    d = ((cps[s] - s) if s != 0xFFFF else 1) % 65536
    return d - 65536 if d > 32767 else d
deltas = b"".join(struct.pack(">h", delta(s)) for s, e in segs)
offs = b"\0\0" * sc
import math
es = int(math.log2(sc)); sr = 2 * (2 ** es)
sub = struct.pack(">HHHHHHH", 4, 16 + sc * 8, 0, sc * 2, sr, es, sc * 2 - sr) + ends + b"\0\0" + starts + deltas + offs
cmap = struct.pack(">HH", 0, 2) + struct.pack(">HHI", 0, 3, 20) + struct.pack(">HHI", 3, 1, 20) + sub

now = int(time.time()) + 2082844800
head = struct.pack(">IIIIHHQQhhhhHHhhh", 0x00010000, 0x00010000, 0, 0x5F0F3CF5, 0b1011, EM, now, now,
                   0, -DESC, 6 * U, ASC, 0, 8, 2, 1, 0)
hhea = struct.pack(">IhhhHhhhhhhhhhhhH", 0x00010000, ASC, -DESC, 0, ADV, 0, 0, ADV, 1, 0, 0, 0, 0, 0, 0, 0, n)
maxp = struct.pack(">IHHHHHHHHHHHHHH", 0x00010000, n, maxpts, maxcont, 0, 0, 2, 0, 0, 0, 0, 0, 0, 0, 0)
post = struct.pack(">IIhhIIIII", 0x00030000, 0, -U, U // 2, 1, 0, 0, 0, 0)
os2 = struct.pack(">HhHHHhhhhhhhhhhh", 4, ADV, 700 if BOLD else 400, 5, 0, 650, 700, 0, 140, 650, 700, 0, 480, 50, 260, 0)
os2 += b"\0" * 10 + b"\0" * 16 + b"CAMD" + struct.pack(">HHH", 0x20 if BOLD else 0x40, 0x20, 0xFFFF)
os2 += struct.pack(">hhhHH", ASC, -DESC, 0, ASC, DESC) + struct.pack(">II", 1, 0)
os2 += struct.pack(">hhHHH", 4 * U, 7 * U, 0, 0x20, 0)

def name_table():
    style = "Bold" if BOLD else "Regular"
    recs = [(1, "GBCam Pixel"), (2, style), (3, "GBCam Pixel " + style), (4, "GBCam Pixel " + style), (5, "Version 1.0"), (6, "GBCamPixel-" + style)]
    data = b""; out = b""
    for nid, txt in recs:
        b = txt.encode("utf-16-be")
        out += struct.pack(">HHHHHH", 3, 1, 0x409, nid, len(b), len(data)); data += b
    return struct.pack(">HHH", 0, len(recs), 6 + 12 * len(recs)) + out + data

tables = {b"OS/2": os2, b"cmap": cmap, b"glyf": glyf, b"head": head, b"hhea": hhea, b"hmtx": hmtx,
          b"loca": loca_b, b"maxp": maxp, b"name": name_table(), b"post": post}

def checksum(b):
    b += b"\0" * ((4 - len(b) % 4) % 4)
    return sum(struct.unpack(">%dI" % (len(b) // 4), b)) & 0xFFFFFFFF

tags = sorted(tables)
nt = len(tags); es = int(math.log2(nt)); sr = 16 * (2 ** es)
font = struct.pack(">IHHHH", 0x00010000, nt, sr, es, nt * 16 - sr)
offset = 12 + 16 * nt
dir_ = b""; body = b""
for t in tags:
    d = tables[t]
    dir_ += struct.pack(">4sIII", t, checksum(d), offset + len(body), len(d))
    body += d + b"\0" * ((4 - len(d) % 4) % 4)
font += dir_ + body
adj = (0xB1B0AFBA - checksum(font)) & 0xFFFFFFFF
# patch checkSumAdjustment in head (offset 8 within head)
pos = 12 + 16 * nt
for t in tags:
    if t == b"head": break
    pos += len(tables[t]) + ((4 - len(tables[t]) % 4) % 4)
font = font[:pos + 8] + struct.pack(">I", adj) + font[pos + 12:]
out = root / ("app/src/main/res/font/pixel5x7_bold.ttf" if BOLD else "app/src/main/res/font/pixel5x7.ttf")
out.write_bytes(font)
print(out, len(font), "bytes,", n, "glyphs")
