#version 300 es
// Copyright (c) 2026 Starbright Lab.
// Copyright (c) 2026 MrFruitDude and the contributors of this library.
// MIT licence, see LICENSE in the root of this source tree.

// The frosting: one way of a Gaussian blur. Draw it twice, once each way.
precision highp float;

uniform sampler2D uTex;
uniform vec4 uWin;              // see quad.vert
uniform vec2 uDir;              // 1, 0 or 0, 1
uniform float uFrosting;        // standard deviation in px of the target, at most 7
in vec2 vP;
out vec4 o;

void main() {
    vec3 c = vec3(0.0);
    float sum = 0.0, s = max(uFrosting, 0.01);
    for (int i = -21; i <= 21; i++) {
        float x = float(i), k = exp(-x * x / (2.0 * s * s));
        c += k * texture(uTex, (vP + uDir * x) / uWin.xy).rgb;
        sum += k;
    }
    o = vec4(c / sum, 1.0);
}
