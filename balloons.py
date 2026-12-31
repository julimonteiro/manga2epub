#!/usr/bin/env python3
"""
Speech balloon positions for the guided reading mode of the web reader. A balloon is a white region that
encloses rows of similar-sized dark marks (text). Positions are cached per chapter; pages and EPUBs are not changed.

Usage: python3 balloons.py <chapter.epub> [...]   (computes the positions ahead of time)
"""

import hashlib
import io
import json
import os
import queue
import re
import subprocess
import sys
import threading
import time
import zipfile
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parent
CACHE_DIR = ROOT / ".balloons"
CACHE_DAYS = 365  # tiny files; redoing a whole library is what costs
VERSION = 5

_lock = threading.Lock()
_queue: queue.Queue = queue.Queue()
_worker = None


def components(mask, w, h):
    """4-connected components of truthy bytes: yields lists of indexes."""
    seen = bytearray(w * h)
    for start in range(w * h):
        if not mask[start] or seen[start]:
            continue
        seen[start] = 1
        q, out = [start], []
        while q:
            i = q.pop()
            out.append(i)
            x = i % w
            for j in (i - w, i + w, i - 1 if x else -1, i + 1 if x < w - 1 else -1):
                if 0 <= j < w * h and mask[j] and not seen[j]:
                    seen[j] = 1
                    q.append(j)
        yield out

def looks_like_text(holes, W, H):
    """Most of the ink must sit in horizontal rows of similar-sized marks, which faces and clothes do not."""
    marks, total = [], 0
    for c in components(holes, W, H):
        total += len(c)
        ys = [i // W for i in c]; xs = [i % W for i in c]
        x0, x1, y0, y1 = min(xs), max(xs) + 1, min(ys), max(ys) + 1
        if 6 <= y1 - y0 <= 48 and x1 - x0 <= 160 and len(c) >= 8:
            marks.append((x0, x1, y0, y1, len(c)))
    rows = []
    for m in sorted(marks):
        h = m[3] - m[2]
        for r in rows:
            last = r[-1]; lh = last[3] - last[2]
            if (abs((m[2] + m[3]) - (last[2] + last[3])) / 2 < 0.35 * min(h, lh)
                    and m[0] - last[1] < 1.3 * max(h, lh) and max(h, lh) < 1.5 * min(h, lh)):
                r.append(m)
                break
        else:
            rows.append([m])
    text = [r for r in rows if len(r) >= 3 or (r[-1][1] - r[0][0]) >= 3 * (r[0][3] - r[0][2])]
    short = [r for r in rows if len(r) >= 2 and r not in text]
    if len(short) >= 2 or (short and text):  # short words: "YES, / SIR."
        text += short
    ink = sum(m[4] for r in text for m in r)
    return len(marks) >= 3 and bool(text) and ink >= 0.6 * total

def detect(img):
    """Balloon boxes (x0, y0, x1, y1) in image pixels, in manga reading order (right to left)."""
    # thresholds below assume a single page about 800 px wide; a two-page spread gets twice that
    scale = (1600 if img.width > img.height else 800) / img.width
    g = img.convert("L").resize((round(img.width * scale), round(img.height * scale)), Image.LANCZOS)
    w, h = g.size
    px = g.tobytes()
    white = bytes(1 if v > 215 else 0 for v in px)
    found = []
    for c in components(white, w, h):
        if len(c) < w * h * 0.004 or len(c) > w * h * 0.2:
            continue
        xs = [i % w for i in c]; ys = [i // w for i in c]
        x0, x1, y0, y1 = min(xs), max(xs) + 1, min(ys), max(ys) + 1
        bw, bh = x1 - x0, y1 - y0
        if bw > w * 0.7 or bh > h * 0.5:
            continue
        # fill holes: whatever cannot be reached from outside the box is inside the balloon
        W, H = bw + 2, bh + 2
        outside = bytearray([1]) * (W * H)
        for i, x, y in zip(c, xs, ys):
            outside[(y - y0 + 1) * W + x - x0 + 1] = 0
        reach = next(components(outside, W, H))
        inside_count = W * H - len(reach)
        holes = bytearray(outside)
        for i in reach:
            holes[i] = 0
        if inside_count / (bw * bh) < 0.55:
            continue
        ink = sum(holes) / inside_count
        if not 0.04 <= ink <= 0.5:
            continue
        if not looks_like_text(holes, W, H):
            continue
        found.append((x0, y0, x1, y1))
    # reading order: horizontal bands top to bottom, right to left inside a band
    found.sort(key=lambda b: b[1])
    bands = []
    for b in found:
        if bands and b[1] - bands[-1][0][1] < h * 0.12:
            bands[-1].append(b)
        else:
            bands.append([b])
    ordered = [b for band in bands for b in sorted(band, key=lambda b: -b[2])]
    return [tuple(round(v / scale) for v in b) for b in ordered]

def panels(img) -> list[tuple[int, int, int, int]]:
    """Panel boxes in image pixels, in reading order: the page is cut along gutters, rows first, then right to left."""
    scale = (1600 if img.width > img.height else 800) / img.width
    g = img.convert("L").resize((round(img.width * scale), round(img.height * scale)), Image.LANCZOS)
    white, black = g.point(lambda v: 255 if v > 225 else 0), g.point(lambda v: 255 if v < 30 else 0)
    min_w, min_h = g.width * 0.12, g.height * 0.08
    # gutters have the colour of the page margin: a white sky inside a panel on a black page is not one
    edge = [g.crop(b).resize((1, 1), Image.BOX).getpixel((0, 0))
            for b in ((0, 0, g.width, 4), (0, g.height - 4, g.width, g.height), (0, 0, 4, g.height), (g.width - 4, 0, g.width, g.height))]
    paper = white if sorted(edge)[2] > 128 else black

    def gutters(box, vertical, slope=0.0) -> list[tuple[int, int]]:
        """Runs of lines, straight or tilted by slope, that have the paper colour all across the box. A panel frame
        crossing a line is enough to rule it out, so white areas inside a panel are not taken for gutters."""
        width, height = box[2] - box[0], box[3] - box[1]
        length = width if vertical else height
        size = (length, 1) if vertical else (1, length)
        shear = (1, slope, -slope * height / 2, 0, 1, 0) if vertical else (1, 0, 0, slope, 1, -slope * width / 2)
        part = paper.crop(box)
        if slope:  # outside the box counts as ink, so a tilted line cannot slip around a frame
            part = part.transform(part.size, Image.AFFINE, shear, Image.NEAREST, fillcolor=0)
        line = part.resize(size, Image.BOX).tobytes()
        runs, start = [], None
        for i in range(length + 1):
            clear = i < length and line[i] >= 254
            if clear and start is None:
                start = i
            elif not clear and start is not None:
                if i - start >= 2:
                    runs.append((start, i))
                start = None
        return runs

    def split(box, vertical):
        """The pieces of the box between gutters in one direction, or None when there is nothing to cut."""
        lo, hi = (0, 2) if vertical else (1, 3)
        length, smallest = box[hi] - box[lo], min_w if vertical else min_h
        edges, start = [], 0
        for a, b in gutters(box, vertical):
            edges.append((start, a))
            start = b
        edges.append((start, length))
        parts = [(a, b) for a, b in edges if b - a >= smallest]
        if len(parts) > 1 or (parts and parts[0][1] - parts[0][0] < length * 0.97):
            return [(box[lo] + a, box[lo] + b) for a, b in parts]
        # no straight gutter: look for a tilted one across the middle of the box
        across = (box[3] - box[1]) if vertical else (box[2] - box[0])
        for step in range(1, 18):
            for slope in (step * 0.02, -step * 0.02):
                inner = [(a, b) for a, b in gutters(box, vertical, slope) if a >= smallest and b <= length - smallest]
                if inner:
                    a, b = max(inner, key=lambda r: r[1] - r[0])
                    lean = int(abs(slope) * across / 2)  # each piece keeps its whole slanted edge
                    return [(box[lo], box[lo] + min(a + lean, length)), (box[lo] + max(b - lean, 0), box[hi])]
        return None

    def cut(box, depth=0):
        if depth < 6:
            for vertical in (False, True):
                parts = split(box, vertical)
                if parts:
                    out = []
                    for a, b in reversed(parts) if vertical else parts:
                        child = (a, box[1], b, box[3]) if vertical else (box[0], a, box[2], b)
                        out += cut(child, depth + 1)
                    return out
        return [box]

    return [tuple(round(v / scale) for v in b) for b in cut((0, 0, g.width, g.height))]


def targets(img) -> list[tuple[int, int, int, int]]:
    """What the guided reading shows, one at a time: every panel of the page, in reading order. A panel grows to
    keep whole the balloons that stick out of it."""
    found, out = detect(img), []
    for cell in panels(img):
        if not img.crop(cell).convert("L").point(lambda v: 255 if 30 < v < 225 else 0).getbbox():
            continue  # a plain white or black area
        boxes = [cell] + [b for b in found
                          if cell[0] <= (b[0] + b[2]) / 2 < cell[2] and cell[1] <= (b[1] + b[3]) / 2 < cell[3]]
        out.append((min(b[0] for b in boxes), min(b[1] for b in boxes),
                    max(b[2] for b in boxes), max(b[3] for b in boxes)))
    return out


def _pages(epub: Path) -> list[str]:
    with zipfile.ZipFile(epub) as z:
        return sorted(n for n in z.namelist() if re.search(r"/page_\d+\.(jpe?g|png|webp)$", n, re.I))


def _cache_file(epub: Path) -> Path:
    # not the folder path: it changes when the "[NEW] - " prefix is added or removed
    st = epub.stat()
    key = hashlib.sha1(f"{epub.name}|{st.st_size}|{st.st_mtime_ns}|{VERSION}".encode()).hexdigest()
    return CACHE_DIR / f"{key}.json"


def _load(path: Path) -> dict:
    try:
        return json.loads(path.read_text())
    except (OSError, ValueError):
        return {}


def page(epub: Path, index: int) -> list[list[float]]:
    """Balloons of one page as fractions of the page size, computed on first use."""
    out = _cache_file(epub)
    with _lock:
        cached = _load(out).get(str(index))
    if cached is not None:
        return cached
    names = _pages(epub)
    if not 0 <= index < len(names):
        raise ValueError("Page not found.")
    with zipfile.ZipFile(epub) as z:
        im = Image.open(io.BytesIO(z.read(names[index])))
        im.load()
    boxes = [[round(x0 / im.width, 4), round(y0 / im.height, 4), round(x1 / im.width, 4), round(y1 / im.height, 4)]
             for x0, y0, x1, y1 in targets(im)]
    with _lock:
        CACHE_DIR.mkdir(exist_ok=True)
        data = _load(out)
        data[str(index)] = boxes
        tmp = out.with_suffix(f".{os.getpid()}-{threading.get_ident()}.tmp")  # several processes may write at once
        tmp.write_text(json.dumps(data))
        tmp.replace(out)
    return boxes


def chapter(epub: Path):
    for i in range(len(_pages(epub))):
        page(epub, i)


def _sweep():
    limit = time.time() - CACHE_DAYS * 86400
    for f in CACHE_DIR.glob("*"):
        if f.stat().st_mtime < limit:
            f.unlink(missing_ok=True)


def _work():
    while True:
        epub = _queue.get()
        # a separate process, one chapter at a time, so the image work does not slow downloads or the web app
        subprocess.run([sys.executable, __file__, str(epub)], check=False, capture_output=True)


def prepare(epub: Path):
    """Queue a freshly downloaded chapter. If this process exits first, the reader computes pages on demand."""
    global _worker
    if getattr(sys, "frozen", False):  # no Python interpreter to start in the standalone executable
        return
    with _lock:
        if _worker is None:
            _worker = threading.Thread(target=_work, daemon=True)
            _worker.start()
    _queue.put(epub)


if __name__ == "__main__":
    CACHE_DIR.mkdir(exist_ok=True)
    _sweep()
    for arg in sys.argv[1:]:
        chapter(Path(arg))
