#!/usr/bin/env bash
# From the films that FilmsTest made in docs/films: one demo of all of them, and previews that move in the README.
set -euo pipefail
cd "$(dirname "$0")/../docs/films"
films=(merge morph lens tune scroll)
fade=0.4
inputs=() graph="" last="[0:v]" at=0
for i in "${!films[@]}"; do
  inputs+=(-i "${films[$i]}.mp4")
  long=$(ffprobe -v error -show_entries format=duration -of csv=p=0 "${films[$i]}.mp4")
  if [ "$i" -gt 0 ]; then
    at=$(awk "BEGIN { print $at - $fade }")
    graph+="$last[$i:v]xfade=transition=fade:duration=$fade:offset=$at[v$i];"
    last="[v$i]"
  fi
  at=$(awk "BEGIN { print $at + $long }")
done
ffmpeg -v error -y "${inputs[@]}" -filter_complex "${graph%;}" -map "$last" -an -c:v libx264 -preset slow -crf 19 -pix_fmt yuv420p -movflags +faststart demo.mp4
preview() { ffmpeg -v error -y -i "$1.mp4" -vf "fps=$2,scale=$3:-2:flags=lanczos" -c:v libwebp_anim -quality "$4" -compression_level 6 -loop 0 -an "$1.webp"; }
for f in "${films[@]}"; do preview "$f" 30 560 70; done
preview demo 25 800 62
ls -la
