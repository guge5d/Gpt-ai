#!/usr/bin/env bash
# Puts the GLSL shaders together as GlassShaders does and has glslangValidator read them.
set -euo pipefail
cd "$(dirname "$0")/../core/src/main/resources/io/github/mrfruitdude/liquidglass/shaders"
out=$(mktemp -d)
trap 'rm -r "$out"' EXIT
for n in 1 4 16; do
  cat head.glsl shapes.glsl glass.glsl main.glsl | sed "s/SHAPES/$n/g" > "$out/shapes$n.frag"
done
cat head.glsl path_head.glsl path.glsl glass.glsl main.glsl > "$out/path.frag"
cp quad.vert blur.frag copy.frag "$out"
for f in "$out"/*; do glslangValidator "$f"; done
