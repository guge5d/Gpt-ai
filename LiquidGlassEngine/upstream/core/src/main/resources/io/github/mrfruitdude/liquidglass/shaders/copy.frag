#version 300 es
// Copyright (c) 2026 Starbright Lab.
// Copyright (c) 2026 MrFruitDude and the contributors of this library.
// MIT licence, see LICENSE in the root of this source tree.

// A picture as it is.
precision highp float;

uniform sampler2D uTex;
uniform vec4 uWin;              // see quad.vert
uniform vec2 uPart;             // the share of the picture that is seen each way, about its middle; 1, 1 is all of it
in vec2 vP;
out vec4 o;

void main() { o = vec4(texture(uTex, 0.5 + (vP / uWin.xy - 0.5) * uPart).rgb, 1.0); }
