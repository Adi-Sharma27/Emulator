#!/usr/bin/env python3
"""Generates valid RGBA PNG launcher icons across all Android mipmap densities using stdlib only."""
import os, struct, zlib

def make_png(size: int, round_mask: bool = False) -> bytes:
    bg = (30, 155, 240, 255)      # #1E9BF0
    bg_dark = (11, 31, 58, 255)   # #0B1F3A
    fg = (7, 22, 41, 255)         # #071629
    rows = []
    # Minimal crisp 5x5 pixel bitmaps for "P" and "C"
    glyph_p = [
        "1110",
        "1001",
        "1110",
        "1000",
        "1000",
    ]
    glyph_c = [
        "0111",
        "1000",
        "1000",
        "1000",
        "0111",
    ]
    cx = cy = (size - 1) / 2.0
    rad = size * 0.46
    scale = max(1, size // 12)
    text_w = 9 * scale
    text_h = 5 * scale
    ox = int((size - text_w) / 2)
    oy = int((size - text_h) / 2)

    for y in range(size):
        row = bytearray([0])
        for x in range(size):
            if round_mask:
                dx, dy = x - cx, y - cy
                if dx * dx + dy * dy > rad * rad:
                    row.extend((0, 0, 0, 0))
                    continue
            else:
                margin = size * 0.08
                if x < margin or x > size - 1 - margin or y < margin or y > size - 1 - margin:
                    row.extend(bg_dark)
                    continue
            gx = (x - ox) // scale
            gy = (y - oy) // scale
            is_fg = False
            if 0 <= gy < 5:
                if 0 <= gx < 4 and glyph_p[gy][gx] == "1":
                    is_fg = True
                elif 5 <= gx < 9 and glyph_c[gy][gx - 5] == "1":
                    is_fg = True
            row.extend(fg if is_fg else bg)
        rows.append(bytes(row))

    raw = b"".join(rows)
    def chunk(tag: bytes, data: bytes) -> bytes:
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    ihdr = struct.pack(">IIBBBBB", size, size, 8, 6, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", zlib.compress(raw, 6)) + chunk(b"IEND", b"")

densities = {
    "mipmap-mdpi": 48,
    "mipmap-hdpi": 72,
    "mipmap-xhdpi": 96,
    "mipmap-xxhdpi": 144,
    "mipmap-xxxhdpi": 192,
}
base = "app/src/main/res"
for folder, px in densities.items():
    d = os.path.join(base, folder)
    os.makedirs(d, exist_ok=True)
    with open(os.path.join(d, "ic_launcher.png"), "wb") as f:
        f.write(make_png(px, round_mask=False))
    with open(os.path.join(d, "ic_launcher_round.png"), "wb") as f:
        f.write(make_png(px, round_mask=True))
print("Generated launcher icons across", len(densities), "densities.")
