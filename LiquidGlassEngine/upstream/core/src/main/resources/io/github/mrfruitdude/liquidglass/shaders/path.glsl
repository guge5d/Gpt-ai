// Copyright (c) 2026 Starbright Lab.
// Copyright (c) 2026 MrFruitDude and the contributors of this library.
// MIT licence, see LICENSE in the root of this source tree.

// The shape of the glass, any outline at all: its depth comes from a picture. Takes the place of shapes.glsl.
// The file before this one has to define: float depthAt(vec2 w), the depth in px at w, positive inside.

uniform float uThere;           // how much there is of the glass, 0 to 1
uniform vec4 uTint;             // colour, not premultiplied; alpha is how strong

float field(vec2 w, out vec2 n, out float there) {
    vec2 g = vec2(depthAt(w + vec2(1.0, 0.0)) - depthAt(w - vec2(1.0, 0.0)),
                  depthAt(w + vec2(0.0, 1.0)) - depthAt(w - vec2(0.0, 1.0)));
    n = -g / max(length(g), 1e-4);
    there = uThere;
    return depthAt(w);
}

vec4 tintAt(vec2 w) { return uTint; }
