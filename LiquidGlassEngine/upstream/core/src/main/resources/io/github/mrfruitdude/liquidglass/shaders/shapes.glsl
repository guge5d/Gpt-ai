// Copyright (c) 2026 Starbright Lab.
// Copyright (c) 2026 MrFruitDude and the contributors of this library.
// MIT licence, see LICENSE in the root of this source tree.

// The shape of the glass: SHAPES rectangles with continuous corners, melted together where they come close.
// Written in what GLSL ES 3.00 and AGSL have in common. SHAPES is to be replaced by a number.
// Positions are px with y downwards, in the same space as the point that is shaded.

uniform vec4 uShape[SHAPES];    // each: centre x, y, half width, half height; a half width below 0 is no shape
uniform vec4 uCorner[SHAPES];   // each: corner radii in px: top left, top right, bottom right, bottom left
uniform vec2 uKind[SHAPES];     // each: how gradually corners bend in, 0 a quarter circle to 1 a continuous corner; how much there is of it, 0 to 1
uniform vec4 uTint[SHAPES];     // each: colour, not premultiplied; alpha is how strong
uniform float uTintFade;        // so far beyond its own shape a tint reaches into the others, px
uniform float uMelt;            // the spacing: edges that face each other begin to melt at half of this, px

// Depth of p, relative to the middle of the shape, inside its outline (negative outside), and which way the edge faces.
// A continuous corner begins 1.53 radii from the corner, if there is room. All of it is measured from one point, as far in:
// so the lens bends straight towards that, which is what the glass this was measured on does. A full circle stays a circle.
float outline(vec2 p, vec2 hs, vec4 radii, float smoothing, out vec2 n) {
    float r = p.x < 0.0 ? (p.y < 0.0 ? radii.x : radii.w) : (p.y < 0.0 ? radii.y : radii.z);
    float room = max(min(hs.x, hs.y), 0.01);
    r = clamp(r, 0.01, room);
    float far = min(r * (1.0 + 0.527 * smoothing), room);
    vec2 q = abs(p) - (hs - far), sg = vec2(p.x < 0.0 ? -1.0 : 1.0, p.y < 0.0 ? -1.0 : 1.0);
    if (min(q.x, q.y) <= 0.0) {
        n = (q.x > q.y ? vec2(1.0, 0.0) : vec2(0.0, 1.0)) * sg;
        return far - max(q.x, q.y);
    }
    float rho = max(length(q), 1e-4), s = 2.0 * q.x * q.y / (rho * rho);
    float k = 0.418 * (1.0 - r / far) * pow(clamp(s, 1e-4, 1.0), 2.549) * (1.0 + 0.267 * (1.0 - s * s));
    n = q / rho * sg;
    return far - rho + k * min(rho, far);
}

// Depth of w inside all shapes together, the way the edge faces, and how much there is of the glass here.
// Shapes are joined one after the other by a smooth union that is as wide as their edges face each other: all of uMelt
// where they lie opposite, nothing where they face the same way. So shapes that lie over each other do not swell. n is the
// mix of both directions and shorter than 1 between them: there the lens and the light go over from one to the other.
float field(vec2 w, out vec2 n, out float there) {
    vec2 g = vec2(0.0);
    float d = -1e5;
    float on = 0.0;
    for (int i = 0; i < SHAPES; i++) {
        if (uShape[i].z >= 0.0) {
            vec2 h = vec2(0.0);
            float e = outline(w - uShape[i].xy, uShape[i].zw, uCorner[i], uKind[i].x, h);
            float k = max(uMelt * clamp(0.5 - 0.5 * dot(g, h), 0.0, 1.0), 1e-3);
            float t = max(k - abs(d - e), 0.0), part = t / (2.0 * k);
            float share = d > e ? part : 1.0 - part;
            g = mix(g, h, share);
            on = mix(on, uKind[i].y, share);
            d = max(d, e) + t * t / (4.0 * k);
        }
    }
    n = g;
    there = on;
    return d;
}

// The colour of the glass at w, not premultiplied: every shape keeps its own, which fades out just beyond it.
vec4 tintAt(vec2 w) {
    vec3 c = vec3(0.0);
    float a = 0.0;
    for (int i = 0; i < SHAPES; i++) {
        if (uShape[i].z >= 0.0 && uTint[i].a > 0.0) {
            vec2 h = vec2(0.0);
            float e = outline(w - uShape[i].xy, uShape[i].zw, uCorner[i], uKind[i].x, h);
            float s = pow(clamp(-e / max(uTintFade, 1e-3), 0.0, 1.0), 1.1);
            float on = uTint[i].a * uKind[i].y * (1.0 - s * s * s * (s * (s * 6.0 - 15.0) + 10.0));
            c = mix(c, uTint[i].rgb, on);
            a = on + a * (1.0 - on);
        }
    }
    return a > 0.0 ? vec4(c / a, a) : vec4(0.0);
}
