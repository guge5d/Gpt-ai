# The shaders by themselves

The files in [`core/src/main/resources/.../shaders`](../core/src/main/resources/io/github/mrfruitdude/liquidglass/shaders) are put
together by joining them. Every uniform is described where it is declared.

| For | Fragment shader | Vertex shader |
|---|---|---|
| WebGL 2, OpenGL ES 3 | `head.glsl` + `shapes.glsl` + `glass.glsl` + `main.glsl` | `quad.vert` |
| the same, any outline | `head.glsl` + `path_head.glsl` + `path.glsl` + `glass.glsl` + `main.glsl` | `quad.vert` |
| AGSL (Android 13) | `head.agsl` + `shapes.glsl` + `glass.glsl` + `main.agsl` | |
| AGSL, any outline | `head.agsl` + `path_head.agsl` + `path.glsl` + `glass.glsl` + `main.agsl` | |

`shapes.glsl`, `path.glsl` and `glass.glsl` keep to what GLSL and AGSL have in common. For Vulkan, Rust or anything else, write a
head of your own: it has to give `vec4 behind(vec2 w)`, the blurred picture at a place in px, and the last part has to call
`vec4 shade(vec2 w)`, whose result is premultiplied.

Replace the word `SHAPES` by the number of rectangles, 1 to 16.

## Drawing

1. Blur the picture into a texture: `blur.frag`, once each way. Its `uFrosting` is the setting `frosting` in px of the target.
2. Draw the picture: `copy.frag`.
3. Blend with `ONE, ONE_MINUS_SRC_ALPHA` and draw one rectangle for each piece of glass, larger than it by its shadow.

## Settings

| Setting | Uniform | Unit |
|---|---|---|
| `aberration` | `uAberration` | share of the bend |
| `lensing` | `uLensing` | times the preset |
| `depth` | `uDepth` | dp |
| `frosting` | `uFrosting` in `blur.frag` | px |
| `highlight` | `uHighlight`, and `uLight` for the angle | times the preset; a unit vector |
| `brightness` | `uBrightness` | share of white |
| `saturation` | `uSaturation` | share |
| `shadow` | `uShadow` | times the preset |
| `tint` | `uTint`, one for each shape; `uTintFade` | not premultiplied; px |
| spacing of a container | `uMelt` | px |

The other uniforms are what a preset is made of. In Kotlin, `GlassUniforms.material(GlassParameters.Clear, density)` has all of them
by name; elsewhere, print that once and take the numbers over. `GlassParameters.forSize` lets small panes bend and blur less.
