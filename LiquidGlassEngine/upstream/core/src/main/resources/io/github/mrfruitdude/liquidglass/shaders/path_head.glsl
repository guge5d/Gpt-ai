// Copyright (c) 2026 Starbright Lab.
// Copyright (c) 2026 MrFruitDude and the contributors of this library.
// MIT licence, see LICENSE in the root of this source tree.

// Only with path.glsl, after head.glsl.

uniform highp sampler2D uField; // the depth in px, positive inside, in the red channel; half floats
uniform vec4 uFieldAt;          // where that picture lies: x, y, width, height in px

float depthAt(vec2 w) { return texture(uField, (w - uFieldAt.xy) / uFieldAt.zw).r; }
