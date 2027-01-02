// Copyright (c) 2026 Starbright Lab.
// Copyright (c) 2026 MrFruitDude and the contributors of this library.
// MIT licence, see LICENSE in the root of this source tree.

// The glass itself. Needs before it:
//   vec4 behind(vec2 w)                              what lies behind the glass at w, blurred; not premultiplied
//   float field(vec2 w, out vec2 n, out float there) see shapes.glsl and path.glsl
//   vec4 tintAt(vec2 w)                              the same
// Written in what GLSL ES 3.00 and AGSL have in common. Lengths are dp unless they are said to be px.
// shade(w) is the colour at w, premultiplied.

uniform float uDensity;         // px in a dp

// What one turns, by the names that the Kotlin API has too. 0 is off, and what the comment calls 1 is as the preset has it.
uniform float uLensing;         // how strongly the edge bends what is behind it: 1 is by uBend.x, 0 to 2
uniform float uDepth;           // how far in the bent edge reaches, 0 to 40
uniform float uAberration;      // by this share of the bend red falls short of green and blue goes beyond it, 0 to 0.5
uniform float uHighlight;       // light and dark along the edge: 1 is by uGlow, uRim and uHair, 0 to 2
uniform float uBrightness;      // added to all of it, -1 to 1
uniform float uSaturation;      // of what is behind it: 0 is grey, 1 as it is, to 2
uniform float uShadow;          // 1 is by uDrop and uRing, 0 to 2
uniform float uPress;           // how far the glass is pressed, 0 to 1
// Frosting is the blur of what is behind the glass, and comes before this: see blur.frag.

// What a preset is made of.
uniform vec4 uBend;             // at the very edge the glass shows what lies this much further in; and with a small share, light from this far outside; that share; how deep it is gone but for a third
uniform vec2 uFace;             // what white becomes, what black becomes
uniform vec4 uGlow;             // light that multiplies, along the edge: facing the light, away from it, sideways; how far in it reaches
uniform vec4 uRim;              // the bright line, added: facing the light, away from it, sideways; its depth
uniform vec4 uEdge;             // half width of the bright line; how narrowly it faces the light; the same of the glow; its colours lie this far apart for an aberration of 1
uniform vec2 uLight;            // the line the light comes along, as a unit vector; 0, 1 is from above and below
uniform vec4 uHair;             // the dark line on the outline: strength, depth (below 0 it lies outside and spares the glass), half width; share that it loses where the edge faces the light
uniform vec4 uSheen;            // more light, added: a soft band where the edge faces the light or away from it, and how deep it reaches; share of the glass's own colour in it and in the bright line; how evenly that line goes round, 0 to 1
uniform vec4 uBleed;            // colour from far in, near the edge: how far in, how deep it is seen, share that lightens, share laid over
uniform float uBleedColor;      // its saturation
uniform vec3 uDrop;             // soft shadow: strength, how far it reaches, how far down it lies
uniform vec4 uRing;             // a shadow in the shape of a ring: strength, how far down, width, blur
uniform vec4 uFinger;           // x, y in px; reach of its light in px; strength 0 to 1

const vec3 LUM = vec3(0.2126, 0.7152, 0.0722);

// Between t, where f is -1, and b, where it is 1, and s, where it is 0. The higher p, the sooner it falls to s.
float byFacing(float f, float t, float b, float s, float p) {
    return s + ((f < 0.0 ? t : b) - s) * pow(max(abs(f), 1e-4), p);
}

// A line at depth c that falls off to nothing within w, averaged over a pixel, in which the depth changes by wide px.
float line(float d, float c, float w, float wide) {
    float h = 0.5 * wide / uDensity;
    vec2 x = clamp((vec2(d + h, d - h) - c) / max(w, 1e-3), -1.0, 1.0);
    vec2 f = x - 0.5 * x * abs(x);
    return (f.x - f.y) * w * uDensity / wide;
}

// How much the edge bends at depth d, 0 to 1: the profile of a quarter circle. Every glass that was measured has this one.
float lens(float d) {
    float t = clamp(1.0 - d / max(uDepth, 1e-3), 0.0, 1.0);
    return 1.0 - sqrt(max(1.0 - t * t, 0.0));
}

float shadowAt(vec2 w) {
    float dark = 0.0;
    if (uShadow <= 0.0) return dark;
    vec2 n = vec2(0.0);
    float there = 0.0;
    if (uDrop.x > 0.0) {
        float o = max(-field(w - vec2(0.0, uDrop.z * uDensity), n, there) / uDensity, 0.0) / max(uDrop.y, 0.01);
        dark = uDrop.x * there * exp(-o * o * 2.0);
    }
    if (uRing.x > 0.0) {
        float o = -field(w - vec2(0.0, uRing.y * uDensity), n, there) / uDensity;
        float ring = uRing.x * there * (1.0 - smoothstep(0.5 * uRing.z, 0.5 * uRing.z + uRing.w, abs(o - 0.5 * uRing.z)));
        dark = 1.0 - (1.0 - dark) * (1.0 - ring);
    }
    return min(dark * uShadow, 1.0);
}

vec4 shade(vec2 w) {
    vec2 n = vec2(0.0);
    float there = 0.0;
    float px = field(w, n, there), d = px / uDensity;
    // How far the depth goes within a px: more across a slanted edge, less between two shapes.
    float wide = max(abs(n.x) + abs(n.y), 0.35);
    float cov = clamp(0.434 + px / wide, 0.0, 1.0) * there;
    float facing = dot(n, uLight), up = min(abs(facing), 1.0);
    float hair = min(uHair.x * uHighlight * line(d, uHair.y, uHair.z * max(wide, 1.0), wide), 1.0) * there * (1.0 - uHair.w * pow(max(up, 1e-4), 1.18));
    float dark = cov < 1.0 ? shadowAt(w) : 0.0;
    if (cov <= 0.0) return vec4(0.0, 0.0, 0.0, 1.0 - (1.0 - hair) * (1.0 - dark));

    float di = max(d, 0.0);
    vec2 f = w - uFinger.xy;
    float near = uFinger.w > 0.0 ? exp(-dot(f, f) / (uFinger.z * uFinger.z)) : 0.0, lit = uFinger.w * near;
    // Larger under the finger.
    vec2 v = w - f * (0.08 * max(uPress, 0.0) * near);

    vec4 at;
    if (d < uDepth) {
        // At the edge the glass shows what lies further in, less and less up to the depth where the bend ends.
        vec2 off = n * ((uBend.x * uLensing * there * lens(di) + di - d) * uDensity);
        at = behind(v - off);
        if (uAberration != 0.0) {
            at.r = behind(v - off * (1.0 - uAberration)).r;
            at.b = behind(v - off * (1.0 + uAberration)).b;
        }
        if (uBend.z > 0.0 && di < 5.0 * uBend.w) {
            vec4 beside = behind(v + n * (uBend.y * uLensing * there * lens(di) * uDensity));
            at.rgb = mix(at.rgb, beside.rgb, uBend.z * exp(-di / max(uBend.w, 1e-3)) * beside.a);
        }
    } else {
        at = behind(v);
    }
    vec3 c = at.rgb;
    c = mix(vec3(dot(c, LUM)), c, uSaturation) * (uFace.x - uFace.y) + uFace.y + uBrightness;
    c = max(c, 0.0);

    if (uBleed.x > 0.0 && d < uBleed.y) {
        float part = 1.0 - di / uBleed.y;
        vec3 b = behind(v - n * (uBleed.x * part * uDensity)).rgb;
        b = clamp(mix(vec3(dot(b, LUM)), b, uBleedColor), 0.0, 1.0);
        part *= part * part;                         // gone before edges that face different ways meet
        c = mix(c, max(c, b), uBleed.z * part);
        c = mix(c, b, uBleed.w * part);
    }
    // A tint keeps the light and dark of what is behind it.
    vec4 tint = tintAt(w);
    c = mix(c, tint.rgb * (0.75 + 0.35 * dot(c, LUM)), tint.a);

    c *= 1.0 + uHighlight * byFacing(facing, uGlow.x, uGlow.y, uGlow.z, uEdge.z) * (1.0 - smoothstep(0.0, max(uGlow.w, 0.01), di));
    c += max(1.0 - c, 0.0) * (0.27 * lit + 0.15 * uFinger.w * uFinger.w * there);
    // The rim, and what it catches of the light of a finger: most where it faces it.
    float a = dot(n, f), catches = 0.55 * lit * a * a / (dot(f, f) + 1.0);
    float apart = uEdge.w * uAberration;
    float way = mix(pow(max(up, 1e-4), uEdge.y), 1.0 - sqrt(max(1.0 - up * up, 0.0)), uSheen.w);
    float rim = uHighlight * (uRim.z + ((facing < 0.0 ? uRim.x : uRim.y) - uRim.z) * way) + catches;
    vec3 light = rim * vec3(line(d, uRim.w - apart, uEdge.x, wide), line(d, uRim.w, uEdge.x, wide), line(d, uRim.w + apart, uEdge.x, wide));
    if (uSheen.x > 0.0 && di < uSheen.y) {
        // It begins below the bright line.
        light += uHighlight * uSheen.x * pow(max(1.0 - di / uSheen.y, 1e-4), 2.34) * pow(clamp((up - 0.19) / 0.81, 1e-4, 1.0), 5.165)
            * clamp((d - 0.0622 * uSheen.y) / (0.0645 * uSheen.y), 0.0, 1.0);
    }
    c += light * (1.0 + uSheen.z * c);

    float body = cov * max(at.a, tint.a);
    float o = (1.0 - body) * (1.0 - dark);           // what is left of the picture beside the glass
    return vec4(clamp(c, 0.0, 1.0) * (body * (uHair.y < 0.0 ? 1.0 : 1.0 - hair)), 1.0 - o * (1.0 - hair));
}
