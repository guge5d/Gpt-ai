#version 300 es
// Copyright (c) 2026 Starbright Lab.
// Copyright (c) 2026 MrFruitDude and the contributors of this library.
// MIT licence, see LICENSE in the root of this source tree.

// One rectangle, drawn as a triangle strip of 4 vertices without any buffers.
precision highp float;

uniform vec4 uWin;              // width and height of the target in px; -1 where the first row of the target is its lowest, as in a window, else 1; unused
uniform vec4 uQuad;             // x, y, width, height in px, y downwards
out vec2 vP;                    // the place in px

void main() {
    vP = uQuad.xy + vec2(gl_VertexID & 1, gl_VertexID >> 1) * uQuad.zw;
    vec2 g = vP / uWin.xy * 2.0 - 1.0;
    gl_Position = vec4(g.x, g.y * uWin.z, 0.0, 1.0);
}
