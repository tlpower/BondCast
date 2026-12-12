#!/bin/bash
# Render the TV wordmark as actual type. Older launcher vector renderers
# disagree on very short arcs in outlined letters.
set -eu
cd "$(dirname "$0")/.."
out=app/src/main/res/drawable-nodpi
mkdir -p "$out"
font="${FONT:-/System/Library/Fonts/Supplemental/Arial Bold.ttf}"
magick -size 1280x720 'gradient:#103354-#091528' \
  -stroke '#66eed4' -strokewidth 22 -fill none \
  -draw 'stroke-linecap round path "M 494,300 V 164 Q 494,140 518,140 H 762 Q 786,140 786,164 V 300 Q 786,324 762,324 H 729 M 494,300 Q 494,324 518,324 H 551"' \
  -stroke none -fill '#66eed4' -draw 'polygon 640,242 751,378 529,378' \
  -font "$font" -gravity center -pointsize 158 -fill '#f4fbff' -annotate +0+169 'BondCast' \
  -resize 640x360 -depth 8 -strip "PNG24:$out/tv_brand.png"
magick -size 768x768 'gradient:#103354-#091528' \
  -stroke '#66eed4' -strokewidth 42 -fill none \
  -draw 'stroke-linecap round path "M 247,500 H 190 Q 142,500 142,452 V 244 Q 142,196 190,196 H 578 Q 626,196 626,244 V 452 Q 626,500 578,500 H 521"' \
  -stroke none -fill '#66eed4' -draw 'polygon 384,363 560,575 208,575' \
  -resize 256x256 -depth 8 -strip "PNG24:$out/launcher.png"
