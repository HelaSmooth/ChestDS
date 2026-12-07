#!/bin/bash
# Regenerates every ChestDS icon file from make_icon.py (needs python3 + ImageMagick).
set -e
cd "$(dirname "$0")/.."
RES=ZalithLauncher/src/main/res
TMP=$(mktemp -d)
python3 tools/make_icon.py "$TMP/icon.ppm"
# adaptive-icon background (108dp at 4x)
magick "$TMP/icon.ppm" -filter point -resize 432x432 -strip "$RES/drawable-nodpi/ic_chestds.png"
# engine screens' icon
magick "$TMP/icon.ppm" -filter point -resize 432x432 -gravity center -crop 384x432+0+0 +repage -resize 311x350 -strip "$RES/drawable/img_launcher.png"
# legacy launcher icons (pre-Android 8)
for pair in mdpi:48 hdpi:72 xhdpi:96 xxhdpi:144 xxxhdpi:192; do
  d=${pair%%:*}; s=${pair##*:}
  magick "$TMP/icon.ppm" -filter point -resize ${s}x${s} -quality 100 "$RES/mipmap-$d/ic_launcher.webp"
  magick "$TMP/icon.ppm" -filter point -resize ${s}x${s} \
    \( -size ${s}x${s} xc:black -fill white -draw "circle $((s/2)),$((s/2)) $((s/2)),0" \) \
    -alpha off -compose CopyOpacity -composite -quality 100 "$RES/mipmap-$d/ic_launcher_round.webp"
done
rm -rf "$TMP"
