#!/usr/bin/env python3
"""Draws ChestDS's icon: a smooth diamond chest front, 27x27 pixels, in ChestDS's teal colours.
Writes a 27x27 PPM to argv[1]; scale it up with nearest-neighbour (see make_icon.sh)."""
import sys

N = 27
# ChestDS palette: teal accent family + dark panel + amber
C = {
    's': (0x10, 0x4A, 0x46),   # seam
    'd': (0x1E, 0x8E, 0x87),   # diamond dark
    'M': (0x2C, 0xB3, 0xA9),   # diamond, lower shade
    'm': (0x35, 0xC9, 0xBE),   # diamond (ChestDS accent)
    'l': (0x7F, 0xE8, 0xDF),   # diamond light
    'w': (0xD8, 0xFF, 0xFA),   # sparkle
    'L': (0x0A, 0x0F, 0x11),   # lid seam (ChestDS ground)
    'a': (0xF2, 0xB3, 0x4A),   # latch (ChestDS amber)
    'A': (0xFF, 0xE3, 0x9A),   # latch light
    'o': (0xB0, 0x7A, 0x1E),   # latch dark
}

px = [['m'] * N for _ in range(N)]

# Smooth diamond panels (lid, body): no slabs. Bevel lit from the top-left, a gentle darkening
# toward the bottom, a diagonal shine and a few sparkles.
def panel(y0, y1, shines):
    h = y1 - y0
    for y in range(y0, y1):
        for x in range(N):
            t = (y - y0) / max(1, h - 1)
            px[y][x] = 'm' if t < 0.55 else 'M'
    for x in range(N):
        px[y0][x] = 'l'
        px[y1 - 1][x] = 'd'
    for y in range(y0, y1 - 1):
        px[y][0] = 'l'
        px[y][N - 1] = 'd'
    px[y0][0] = 'w'
    # diagonal shine streaks: two pixels wide, running down-left
    for sx, length in shines:
        for i in range(length):
            y = y0 + 1 + i
            for dx in (0, 1):
                x = sx - i + dx
                if y0 < y < y1 - 1 and 0 < x < N - 1:
                    px[y][x] = 'l'

panel(0, 13, [(10, 10), (21, 10)])  # lid
panel(14, N, [(10, 11), (23, 11)])  # body

# sparkles
# inside the middle two-thirds, which round and squircle icon masks show
for (x, y) in ((6, 6), (19, 4), (6, 19), (20, 18), (16, 23)):
    px[y][x] = 'w'
    for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
        if px[y + dy][x + dx] in ('m', 'M'):
            px[y + dy][x + dx] = 'l'

# Lid seam: one dark row across the middle (row 13 of 0-26), lid and body the same height
for x in range(N):
    px[13][x] = 'L'

# Latch: a small amber plate, centred on the seam both ways, no keyhole
for y in range(11, 16):
    for x in range(12, 15):
        edge_dark = x == 14 or y == 15
        edge_light = x == 12 or y == 11
        px[y][x] = 'o' if edge_dark else ('A' if edge_light else 'a')

with open(sys.argv[1], 'wb') as f:
    f.write(b'P6 %d %d 255\n' % (N, N))
    for row in px:
        for k in row:
            f.write(bytes(C[k]))
