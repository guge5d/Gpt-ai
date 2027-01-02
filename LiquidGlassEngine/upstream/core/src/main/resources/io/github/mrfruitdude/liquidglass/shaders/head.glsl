#version 300 es
// Copyright (c) 2026 Starbright Lab.
// Copyright (c) 2026 MrFruitDude and the contributors of this library.
// MIT licence, see LICENSE in the root of this source tree.

// Before shapes.glsl or path.glsl and glass.glsl with OpenGL ES 3 or WebGL 2.
precision highp float;
precision highp int;

uniform sampler2D uBehind;      // what lies behind the glass, blurred, its first row on top; covers the whole target
uniform vec4 uWin;              // see quad.vert
in vec2 vP;
out vec4 o;

vec4 behind(vec2 w) { return vec4(texture(uBehind, w / uWin.xy).rgb, 1.0); }
