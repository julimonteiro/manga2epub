#!/usr/bin/env python3
"""
Chapters for the Xteink X4 reader: converts a chapter EPUB into XTCH (pre-rendered 480x800 pages with four gray
levels), the format the CrossPoint firmware displays without decoding images.
"""

import io
import re
import struct
import threading
import time
import zipfile
from pathlib import Path

from PIL import Image, ImageOps

ROOT = Path(__file__).resolve().parent
CACHE_DIR = ROOT / ".reader_cache"  # outside downloads/, so no library scan picks it up
CACHE_DAYS = 7
CACHE_VERSION = 1
WIDTH, HEIGHT = 480, 800
BLACK_POINT, WHITE_POINT, INK_GAMMA = 70, 225, 1.8  # raise INK_GAMMA for darker strokes

_lock = threading.Lock()

_PALETTE = Image.new("P", (1, 1))
_PALETTE.putpalette([0, 0, 0, 85, 85, 85, 170, 170, 170, 255, 255, 255] + [0, 0, 0] * 252)
_PANEL_VALUE = (3, 1, 2, 0)  # palette index -> panel value: 0 white, 1 dark gray, 2 light gray, 3 black
_INK = [0 if v < BLACK_POINT else 255 if v > WHITE_POINT
        else round(((v - BLACK_POINT) / (WHITE_POINT - BLACK_POINT)) ** INK_GAMMA * 255) for v in range(256)]


def _render(data: bytes) -> bytes:
    """One page image as the two bit planes of an XTH page."""
    im = Image.open(io.BytesIO(data)).convert("L")
    if im.width > im.height:  # two-page spread: turn it to use the whole screen
        im = im.rotate(90, expand=True)
    box = ImageOps.invert(im).point(lambda v: 255 if v > 30 else 0).getbbox()
    if box:  # trim the white border so the art gets bigger
        margin = 6
        im = im.crop((max(box[0] - margin, 0), max(box[1] - margin, 0),
                      min(box[2] + margin, im.width), min(box[3] + margin, im.height)))
    fit = ImageOps.contain(im, (WIDTH, HEIGHT), Image.LANCZOS).point(_INK)
    page = Image.new("L", (WIDTH, HEIGHT), 255)
    page.paste(fit, ((WIDTH - fit.width) // 2, (HEIGHT - fit.height) // 2))
    indexed = page.convert("RGB").quantize(palette=_PALETTE, dither=Image.Dither.NONE)
    # XTH stores columns from right to left, eight vertical pixels per byte
    columns = Image.frombytes("L", indexed.size, indexed.tobytes()).transpose(Image.Transpose.ROTATE_90)
    planes = []
    for shift in (1, 0):
        lut = [255 if (_PANEL_VALUE[i] if i < 4 else 0) >> shift & 1 else 0 for i in range(256)]
        planes.append(columns.point(lut).convert("1", dither=Image.Dither.NONE).tobytes())
    return b"".join(planes)


def convert(epub: Path, out: Path):
    with zipfile.ZipFile(epub) as z:
        names = sorted(n for n in z.namelist() if re.search(r"/page_\d+\.(jpe?g|png|webp)$", n, re.I))
        pages = [_render(z.read(n)) for n in names]
    if not pages:
        raise ValueError("The chapter has no pages.")
    table_at = 56
    data_at = table_at + 16 * len(pages)
    table, blobs, offset = [], [], data_at
    for bits in pages:
        blob = struct.pack("<IHHBBIQ", 0x00485458, WIDTH, HEIGHT, 0, 0, len(bits), 0) + bits
        table.append(struct.pack("<QIHH", offset, len(blob), WIDTH, HEIGHT))
        blobs.append(blob)
        offset += len(blob)
    header = struct.pack("<IBBHBBBBIQQQQII", 0x48435458, 1, 0, len(pages), 0, 0, 0, 0, 1,
                         0, table_at, data_at, 0, 0, 0)
    tmp = out.with_suffix(".tmp")
    tmp.write_bytes(header + b"".join(table) + b"".join(blobs))
    tmp.replace(out)


def _sweep():
    limit = time.time() - CACHE_DAYS * 86400
    for f in CACHE_DIR.glob("*/*"):
        if f.stat().st_mtime < limit:
            f.unlink(missing_ok=True)


def chapter(manga_id: str, number: str, epub: Path) -> Path:
    """The converted chapter, built on first use and kept for a few days."""
    out = CACHE_DIR / manga_id / f"{number}-{epub.stat().st_mtime_ns}-v{CACHE_VERSION}.xtch"
    with _lock:
        if not out.exists():
            out.parent.mkdir(parents=True, exist_ok=True)
            _sweep()
            convert(epub, out)
    return out
