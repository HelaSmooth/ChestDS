#!/usr/bin/env python3
"""Draws ChestDS's icon: a diamond chest front, 27x27 pixels, in ChestDS's teal colours.
Writes a 27x27 PPM to argv[1]; scale it up with nearest-neighbour (see make_icon.sh)."""
import sys

N = 27
# ChestDS palette: teal accent family + dark panel + amber
C = {
    'k': (0x07, 0x1E, 0x1E),   # seam shadow
    's': (0x10, 0x4A, 0x46),   # seam
    'd': (0x1E, 0x8E, 0x87),   # diamond dark
    'm': (0x35, 0xC9, 0xBE),   # diamond (ChestDS accent)
    'l': (0x7F, 0xE8, 0xDF),   # diamond light
    'w': (0xD8, 0xFF, 0xFA),   # sparkle
    'b': (0x1D, 0x2A, 0x2F),   # band (ChestDS raised)
    'B': (0x33, 0x46, 0x4D),   # band light
    'r': (0xC5, 0xD6, 0xD4),   # rivet
    'L': (0x0A, 0x0F, 0x11),   # lid seam (ChestDS ground)
    'a': (0xF2, 0xB3, 0x4A),   # latch (ChestDS amber)
    'A': (0xFF, 0xE3, 0x9A),   # latch light
    'o': (0xB0, 0x7A, 0x1E),   # latch dark
    'h': (0x2A, 0x1A, 0x0C),   # keyhole
}

px = [['m'] * N for _ in range(N)]

# Diamond slabs: rows of 4 (3 px face + 1 px seam), offset like bricks; each slab is lit top-left.
def slabs(y0, y1, offset):
    for y in range(y0, y1):
        row = (y - y0) % 4
        stagger = ((y - y0) // 4 + offset) % 2 * 4
        for x in range(N):
            col = (x + stagger) % 8
            if row == 3:
                px[y][x] = 's'
            elif col == 7:
                px[y][x] = 's'
            elif row == 0 and col == 0:
                px[y][x] = 'w'
            elif row == 0 or col == 0:
                px[y][x] = 'l'
            elif row == 2 or col == 6:
                px[y][x] = 'd'
            else:
                px[y][x] = 'm'

slabs(0, 10, 0)    # lid
slabs(12, N, 1)    # body

# Lid seam
for x in range(N):
    px[10][x] = 'L'
    px[11][x] = 'k'

# Vertical bands with rivets
for bx in (6, 19):
    for y in range(N):
        if y in (10, 11):
            continue
        px[y][bx] = 'B'
        px[y][bx + 1] = 'b'
    for y in (2, 7, 15, 20, 25):
        px[y][bx] = 'r'

# Latch (amber plate with keyhole), straddling the lid seam
for y in range(7, 16):
    for x in range(11, 16):
        edge_dark = x == 15 or y == 15
        edge_light = x == 11 or y == 7
        px[y][x] = 'o' if edge_dark else ('A' if edge_light else 'a')
px[11][13] = 'h'
px[12][13] = 'h'
px[13][13] = 'h'

with open(sys.argv[1], 'wb') as f:
    f.write(b'P6 %d %d 255\n' % (N, N))
    for row in px:
        for k in row:
            f.write(bytes(C[k]))
