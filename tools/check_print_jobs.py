"""Compare CamDump's Brother print jobs with the brother_ql and ptouch Python libraries.

Usage: PRINT_REF_OUT=<dir> ./gradlew testDebugUnitTest --tests '*PrintJobsTest*'
       <python with brother_ql + ptouch> tools/check_print_jobs.py <dir>
Raster rows are compared after unpacking, since two PackBits encoders may pick different (equally valid) runs.
"""
import sys, pathlib
from PIL import Image
from brother_ql.raster import BrotherQLRaster
from brother_ql.conversion import convert
import ptouch
from ptouch import PTE550W, Label


def unpack(data):
    out, i = bytearray(), 0
    while i < len(data):
        n = data[i]; i += 1
        if n < 128:
            out += data[i:i + n + 1]; i += n + 1
        elif n != 128:
            out += bytes([data[i]]) * (257 - n); i += 1
    return bytes(out)


def tokens(job):
    """Split a Brother raster job into commands, with raster rows unpacked."""
    t, i = [], 0
    while i < len(job):
        b = job[i]
        if b == 0:
            j = i
            while j < len(job) and job[j] == 0: j += 1
            t.append(("invalidate", j - i)); i = j
        elif job[i:i + 2] == b"\x1b@": t.append(("init",)); i += 2
        elif job[i:i + 3] == b"\x1biz": t.append(("iz", job[i + 3:i + 13])); i += 13
        elif job[i:i + 3] == b"\x1bid": t.append(("id", job[i + 3:i + 5])); i += 5
        elif job[i:i + 3] == b"\x1biS": t.append(("iS",)); i += 3
        elif job[i:i + 2] == b"\x1bi": t.append(("i" + chr(job[i + 2]), job[i + 3])); i += 4
        elif b == 0x4D: t.append(("M", job[i + 1])); i += 2
        elif b == 0x67: n = job[i + 2]; t.append(("row", unpack(job[i + 3:i + 3 + n]))); i += 3 + n
        elif b == 0x47: n = job[i + 1] | job[i + 2] << 8; t.append(("row", unpack(job[i + 3:i + 3 + n]))); i += 3 + n
        elif b == 0x5A: t.append(("row", bytes(16))); i += 1
        elif b in (0x0C, 0x1A): t.append(("print", b)); i += 1
        else: raise ValueError(f"unknown byte {b:#x} at {i}")
    return t


def compare(name, ours, ref):
    a, b = tokens(ours), tokens(ref)
    if a == b:
        print(f"OK   {name}: {len(a)} commands, {sum(1 for x in a if x[0] == 'row')} rows"); return True
    for k, (x, y) in enumerate(zip(a, b)):
        if x != y:
            print(f"DIFF {name} at command {k}: ours={x!r:.120} ref={y!r:.120}"); break
    else:
        print(f"DIFF {name}: {len(a)} vs {len(b)} commands")
    return False


class Capture:
    def __init__(self): self.data = b""
    def connect(self, printer): pass
    def write(self, data): self.data += data


d = pathlib.Path(sys.argv[1]); ok = True
for f in sorted(d.glob("ql_*.pbm")):
    label = f.stem[3:]
    img = Image.open(f).convert("RGB")
    # rotate=0: brother_ql's "auto" turns square die-cut pictures sideways; CamDump keeps them upright.
    ref = convert(BrotherQLRaster("QL-710W"), [img], label, cut=True, compress=True, hq=True, dither=False, rotate=0)
    ok &= compare(f.stem, (d / f"{f.stem}.bin").read_bytes(), ref)
tapes = {"12": ptouch.Tape12mm, "24": ptouch.Tape24mm}
for f in sorted(d.glob("pt_*.pbm")):
    w = f.stem[3:]
    cap = Capture()
    PTE550W(cap).print(Label(Image.open(f).convert("RGB"), tapes[w]), margin_mm=2.0)
    ok &= compare(f.stem, (d / f"{f.stem}.bin").read_bytes(), cap.data)
sys.exit(0 if ok else 1)
