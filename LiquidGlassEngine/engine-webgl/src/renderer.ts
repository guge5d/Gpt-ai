import { defaultGlassParameters, type GlassParameters, type GlassShape, type RendererOptions } from "./types.js";

const VERTEX = `#version 300 es
precision highp float;
uniform vec4 uWin;
uniform vec4 uQuad;
out vec2 vP;
void main() {
  vP = uQuad.xy + vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1)) * uQuad.zw;
  vec2 g = vP / uWin.xy * 2.0 - 1.0;
  gl_Position = vec4(g.x, g.y * uWin.z, 0.0, 1.0);
}`;

const FRAGMENT_HEAD = `#version 300 es
precision highp float;
precision highp int;
uniform sampler2D uBehind;
uniform vec4 uWin;
in vec2 vP;
out vec4 o;
vec4 behind(vec2 w) { return vec4(texture(uBehind, w / uWin.xy).rgb, 1.0); }
`;

const SHAPES = `
// Fixed-size uniform arrays keep the shader portable across WebGL 2 drivers.
const int MAX_SHAPES = 16;
uniform int uShapeCount;
uniform vec4 uShape[MAX_SHAPES];
uniform vec4 uCorner[MAX_SHAPES];
uniform vec2 uKind[MAX_SHAPES];
uniform vec4 uTint[MAX_SHAPES];
uniform float uTintFade;
uniform float uMelt;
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
float field(vec2 w, out vec2 n, out float there) {
  vec2 g = vec2(0.0); float d = -1e5; float on = 0.0;
  for (int i = 0; i < MAX_SHAPES; i++) {
    if (i < uShapeCount) {
      vec2 h = vec2(0.0);
      float e = outline(w - uShape[i].xy, uShape[i].zw, uCorner[i], uKind[i].x, h);
      float k = max(uMelt * clamp(0.5 - 0.5 * dot(g, h), 0.0, 1.0), 1e-3);
      float t = max(k - abs(d - e), 0.0), part = t / (2.0 * k);
      float share = d > e ? part : 1.0 - part;
      g = mix(g, h, share); on = mix(on, uKind[i].y, share);
      d = max(d, e) + t * t / (4.0 * k);
    }
  }
  n = g; there = on; return d;
}
vec4 tintAt(vec2 w) {
  vec3 c = vec3(0.0); float a = 0.0;
  for (int i = 0; i < MAX_SHAPES; i++) {
    if (i < uShapeCount && uTint[i].a > 0.0) {
      vec2 h = vec2(0.0);
      float e = outline(w - uShape[i].xy, uShape[i].zw, uCorner[i], uKind[i].x, h);
      float s = pow(clamp(-e / max(uTintFade, 1e-3), 0.0, 1.0), 1.1);
      float on = uTint[i].a * uKind[i].y * (1.0 - s * s * s * (s * (s * 6.0 - 15.0) + 10.0));
      c = mix(c, uTint[i].rgb, on); a = on + a * (1.0 - on);
    }
  }
  return a > 0.0 ? vec4(c / a, a) : vec4(0.0);
}
`;

const GLASS = `
// Optical lens, rim, sheen, bleed and shadow equations adapted unchanged from upstream glass.glsl.
uniform float uDensity;
uniform float uLensing; uniform float uDepth; uniform float uAberration;
uniform float uHighlight; uniform float uBrightness; uniform float uSaturation;
uniform float uShadow; uniform float uPress;
uniform vec4 uBend; uniform vec2 uFace; uniform vec4 uGlow; uniform vec4 uRim;
uniform vec4 uEdge; uniform vec2 uLight; uniform vec4 uHair; uniform vec4 uSheen;
uniform vec4 uBleed; uniform float uBleedColor; uniform vec3 uDrop;
uniform vec4 uRing; uniform vec4 uFinger;
const vec3 LUM = vec3(0.2126, 0.7152, 0.0722);
float byFacing(float f, float t, float b, float s, float p) {
  return s + ((f < 0.0 ? t : b) - s) * pow(max(abs(f), 1e-4), p);
}
float line(float d, float c, float w, float wide) {
  float h = 0.5 * wide / uDensity;
  vec2 x = clamp((vec2(d + h, d - h) - c) / max(w, 1e-3), -1.0, 1.0);
  vec2 f = x - 0.5 * x * abs(x);
  return (f.x - f.y) * w * uDensity / wide;
}
float lens(float d) {
  float t = clamp(1.0 - d / max(uDepth, 1e-3), 0.0, 1.0);
  return 1.0 - sqrt(max(1.0 - t * t, 0.0));
}
float shadowAt(vec2 w) {
  float dark = 0.0; vec2 n = vec2(0.0); float there = 0.0;
  if (uShadow <= 0.0) return dark;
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
  vec2 n = vec2(0.0); float there = 0.0;
  float px = field(w, n, there), d = px / uDensity;
  float wide = max(abs(n.x) + abs(n.y), 0.35);
  float cov = clamp(0.434 + px / wide, 0.0, 1.0) * there;
  float facing = dot(n, uLight), up = min(abs(facing), 1.0);
  float hair = min(uHair.x * uHighlight * line(d, uHair.y, uHair.z * max(wide, 1.0), wide), 1.0) * there * (1.0 - uHair.w * pow(max(up, 1e-4), 1.18));
  float dark = cov < 1.0 ? shadowAt(w) : 0.0;
  if (cov <= 0.0) return vec4(0.0, 0.0, 0.0, 1.0 - (1.0 - hair) * (1.0 - dark));
  float di = max(d, 0.0);
  vec2 f = w - uFinger.xy;
  float near = uFinger.w > 0.0 ? exp(-dot(f, f) / (uFinger.z * uFinger.z)) : 0.0, lit = uFinger.w * near;
  vec2 v = w - f * (0.08 * max(uPress, 0.0) * near);
  vec4 at;
  if (d < uDepth) {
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
  } else at = behind(v);
  vec3 c = at.rgb;
  c = mix(vec3(dot(c, LUM)), c, uSaturation) * (uFace.x - uFace.y) + uFace.y + uBrightness;
  c = max(c, 0.0);
  if (uBleed.x > 0.0 && d < uBleed.y) {
    float part = 1.0 - di / uBleed.y;
    vec3 b = behind(v - n * (uBleed.x * part * uDensity)).rgb;
    b = clamp(mix(vec3(dot(b, LUM)), b, uBleedColor), 0.0, 1.0);
    part *= part * part;
    c = mix(c, max(c, b), uBleed.z * part);
    c = mix(c, b, uBleed.w * part);
  }
  vec4 tint = tintAt(w);
  c = mix(c, tint.rgb * (0.75 + 0.35 * dot(c, LUM)), tint.a);
  c *= 1.0 + uHighlight * byFacing(facing, uGlow.x, uGlow.y, uGlow.z, uEdge.z) * (1.0 - smoothstep(0.0, max(uGlow.w, 0.01), di));
  c += max(1.0 - c, 0.0) * (0.27 * lit + 0.15 * uFinger.w * uFinger.w * there);
  float a = dot(n, f), catches = 0.55 * lit * a * a / (dot(f, f) + 1.0);
  float apart = uEdge.w * uAberration;
  float way = mix(pow(max(up, 1e-4), uEdge.y), 1.0 - sqrt(max(1.0 - up * up, 0.0)), uSheen.w);
  float rim = uHighlight * (uRim.z + ((facing < 0.0 ? uRim.x : uRim.y) - uRim.z) * way) + catches;
  vec3 light = rim * vec3(line(d, uRim.w - apart, uEdge.x, wide), line(d, uRim.w, uEdge.x, wide), line(d, uRim.w + apart, uEdge.x, wide));
  if (uSheen.x > 0.0 && di < uSheen.y) {
    light += uHighlight * uSheen.x * pow(max(1.0 - di / uSheen.y, 1e-4), 2.34) * pow(clamp((up - 0.19) / 0.81, 1e-4, 1.0), 5.165) * clamp((d - 0.0622 * uSheen.y) / (0.0645 * uSheen.y), 0.0, 1.0);
  }
  c += light * (1.0 + uSheen.z * c);
  float body = cov * max(at.a, tint.a);
  float o = (1.0 - body) * (1.0 - dark);
  return vec4(clamp(c, 0.0, 1.0) * (body * (uHair.y < 0.0 ? 1.0 : 1.0 - hair)), 1.0 - o * (1.0 - hair));
}
void main() { o = shade(vP); }
`;

export class LiquidGlassRenderer {
  private readonly gl: WebGL2RenderingContext;
  private readonly program: WebGLProgram;
  private readonly texture: WebGLTexture;
  private readonly vao: WebGLVertexArrayObject;
  private shapes: readonly GlassShape[];
  private parameters: GlassParameters;
  private backdrop: CanvasImageSource;
  private readonly maxPixelRatio: number;
  private disposed = false;
  private contextLost = false;

  constructor(private readonly canvas: HTMLCanvasElement, options: RendererOptions) {
    const gl = canvas.getContext("webgl2", {
      alpha: true, premultipliedAlpha: true, antialias: true,
      depth: false, stencil: false, preserveDrawingBuffer: false
    });
    if (!gl) throw new Error("WebGL 2 is unavailable; this renderer does not silently downgrade to WebGL 1.");
    this.gl = gl;
    this.validateShapes(options.shapes);
    this.shapes = [...options.shapes];
    this.parameters = { ...defaultGlassParameters, ...options.parameters };
    this.validateParameters(this.parameters);
    this.backdrop = options.backdrop;
    this.maxPixelRatio = Math.max(1, options.maxPixelRatio ?? 2);
    this.program = this.createProgram(VERTEX, FRAGMENT_HEAD + SHAPES + GLASS);
    const texture = gl.createTexture();
    const vao = gl.createVertexArray();
    if (!texture || !vao) throw new Error("Unable to allocate WebGL resources.");
    this.texture = texture;
    this.vao = vao;
    gl.bindVertexArray(vao);
    gl.bindTexture(gl.TEXTURE_2D, texture);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
    gl.pixelStorei(gl.UNPACK_FLIP_Y_WEBGL, 1);
    gl.enable(gl.BLEND);
    gl.blendFunc(gl.ONE, gl.ONE_MINUS_SRC_ALPHA);
    this.canvas.addEventListener("webglcontextlost", this.onContextLost);
    this.canvas.addEventListener("webglcontextrestored", this.onContextRestored);
    this.resize();
  }

  update(options: Partial<Pick<RendererOptions, "backdrop" | "shapes" | "parameters">>): void {
    this.assertAlive();
    if (options.backdrop !== undefined) this.backdrop = options.backdrop;
    if (options.shapes !== undefined) {
      this.validateShapes(options.shapes);
      this.shapes = [...options.shapes];
    }
    if (options.parameters !== undefined) {
      const next = { ...this.parameters, ...options.parameters };
      this.validateParameters(next);
      this.parameters = next;
    }
  }

  resize(): void {
    this.assertAlive();
    const ratio = Math.min(window.devicePixelRatio || 1, this.maxPixelRatio);
    const width = Math.max(1, Math.round(this.canvas.clientWidth * ratio));
    const height = Math.max(1, Math.round(this.canvas.clientHeight * ratio));
    if (this.canvas.width !== width || this.canvas.height !== height) {
      this.canvas.width = width; this.canvas.height = height;
    }
    this.gl.viewport(0, 0, width, height);
  }

  render(): void {
    this.assertAlive();
    const gl = this.gl;
    if (this.contextLost || gl.isContextLost()) return;
    if (this.shapes.length === 0) {
      gl.clearColor(0, 0, 0, 0);
      gl.clear(gl.COLOR_BUFFER_BIT);
      return;
    }
    const p = this.parameters;
    gl.clearColor(0, 0, 0, 0);
    gl.clear(gl.COLOR_BUFFER_BIT);
    const ratio = Math.min(window.devicePixelRatio || 1, this.maxPixelRatio);
    const width = this.canvas.width, height = this.canvas.height;
    gl.useProgram(this.program);
    gl.bindVertexArray(this.vao);
    gl.activeTexture(gl.TEXTURE0);
    gl.bindTexture(gl.TEXTURE_2D, this.texture);
    try {
      gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, this.backdrop);
    } catch (error) {
      throw new Error("Backdrop upload failed. Supply a loaded, same-origin or CORS-enabled CanvasImageSource.", { cause: error });
    }
    this.v4("uWin", [width, height, -1, 0]);
    this.v4("uQuad", [0, 0, width, height]);
    this.i("uBehind", 0);
    this.f("uDensity", ratio);
    this.i("uShapeCount", this.shapes.length);
    const shapeData = new Float32Array(16 * 4);
    const cornerData = new Float32Array(16 * 4);
    const kindData = new Float32Array(16 * 2);
    const tintData = new Float32Array(16 * 4);
    this.shapes.forEach((shape, index) => {
      shapeData.set([shape.x * ratio, shape.y * ratio, shape.halfWidth * ratio, shape.halfHeight * ratio], index * 4);
      cornerData.set((shape.corners ?? [18,18,18,18]).map(v => v * ratio), index * 4);
      kindData.set([shape.cornerSmoothing ?? 0.8, shape.presence ?? 1], index * 2);
      tintData.set(shape.tint ?? [0,0,0,0], index * 4);
    });
    const shapeLoc = this.location("uShape[0]");
    const cornerLoc = this.location("uCorner[0]");
    const kindLoc = this.location("uKind[0]");
    const tintLoc = this.location("uTint[0]");
    if (shapeLoc) gl.uniform4fv(shapeLoc, shapeData);
    if (cornerLoc) gl.uniform4fv(cornerLoc, cornerData);
    if (kindLoc) gl.uniform2fv(kindLoc, kindData);
    if (tintLoc) gl.uniform4fv(tintLoc, tintData);
    this.f("uTintFade", p.tintFade * ratio); this.f("uMelt", p.melt * ratio);
    this.f("uLensing", p.lensing); this.f("uDepth", p.depth); this.f("uAberration", p.aberration);
    this.f("uHighlight", p.highlight); this.f("uBrightness", p.brightness); this.f("uSaturation", p.saturation);
    this.f("uShadow", p.shadow); this.f("uPress", p.press);
    this.v4("uBend", p.bend.map(v => v * ratio)); this.v2("uFace", p.face);
    this.v4("uGlow", [p.glow[0],p.glow[1],p.glow[2],p.glow[3]*ratio]);
    this.v4("uRim", p.rim); this.v4("uEdge", p.edge.map(v => v * ratio));
    this.v2("uLight", p.light); this.v4("uHair", [p.hair[0],p.hair[1],p.hair[2]*ratio,p.hair[3]]);
    this.v4("uSheen", [p.sheen[0],p.sheen[1]*ratio,p.sheen[2],p.sheen[3]]);
    this.v4("uBleed", [p.bleed[0]*ratio,p.bleed[1]*ratio,p.bleed[2],p.bleed[3]]);
    this.f("uBleedColor", p.bleedColor); this.v3("uDrop", [p.drop[0],p.drop[1]*ratio,p.drop[2]*ratio]);
    this.v4("uRing", [p.ring[0],p.ring[1]*ratio,p.ring[2]*ratio,p.ring[3]*ratio]);
    this.v4("uFinger", [p.finger[0]*ratio,p.finger[1]*ratio,p.finger[2]*ratio,p.finger[3]]);
    gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4);
  }

  dispose(): void {
    if (this.disposed) return;
    this.canvas.removeEventListener("webglcontextlost", this.onContextLost);
    this.canvas.removeEventListener("webglcontextrestored", this.onContextRestored);
    if (!this.contextLost && !this.gl.isContextLost()) {
      this.gl.deleteTexture(this.texture);
      this.gl.deleteVertexArray(this.vao);
      this.gl.deleteProgram(this.program);
    }
    this.disposed = true;
  }

  private createProgram(vertexSource: string, fragmentSource: string): WebGLProgram {
    const gl = this.gl;
    const compile = (type: number, source: string): WebGLShader => {
      const shader = gl.createShader(type);
      if (!shader) throw new Error("Unable to allocate shader.");
      gl.shaderSource(shader, source); gl.compileShader(shader);
      if (!gl.getShaderParameter(shader, gl.COMPILE_STATUS)) {
        const log = gl.getShaderInfoLog(shader) ?? "Unknown shader compilation error.";
        gl.deleteShader(shader); throw new Error(log);
      }
      return shader;
    };
    const vs = compile(gl.VERTEX_SHADER, vertexSource);
    let fs: WebGLShader;
    try {
      fs = compile(gl.FRAGMENT_SHADER, fragmentSource);
    } catch (error) {
      gl.deleteShader(vs);
      throw error;
    }
    const program = gl.createProgram();
    if (!program) {
      gl.deleteShader(vs);
      gl.deleteShader(fs);
      throw new Error("Unable to allocate shader program.");
    }
    gl.attachShader(program, vs); gl.attachShader(program, fs); gl.linkProgram(program);
    gl.deleteShader(vs); gl.deleteShader(fs);
    if (!gl.getProgramParameter(program, gl.LINK_STATUS)) {
      const log = gl.getProgramInfoLog(program) ?? "Unknown shader link error.";
      gl.deleteProgram(program); throw new Error(log);
    }
    return program;
  }

  private location(name: string): WebGLUniformLocation | null { return this.gl.getUniformLocation(this.program, name); }
  private f(name: string, value: number): void { const u=this.location(name); if(u) this.gl.uniform1f(u,value); }
  private i(name: string, value: number): void { const u=this.location(name); if(u) this.gl.uniform1i(u,value); }
  private v2(name: string, value: readonly number[]): void { const u=this.location(name); if(u) this.gl.uniform2fv(u,new Float32Array(value)); }
  private v3(name: string, value: readonly number[]): void { const u=this.location(name); if(u) this.gl.uniform3fv(u,new Float32Array(value)); }
  private v4(name: string, value: readonly number[]): void { const u=this.location(name); if(u) this.gl.uniform4fv(u,new Float32Array(value)); }
  private validateParameters(parameters: GlassParameters): void {
    for (const [name, value] of Object.entries(parameters)) {
      const values = Array.isArray(value) ? value : [value];
      if (!values.every(Number.isFinite)) throw new TypeError(`Glass parameter ${name} contains a non-finite value.`);
    }
    if (parameters.depth <= 0) throw new RangeError("Glass depth must be positive.");
    if (parameters.saturation < 0) throw new RangeError("Glass saturation cannot be negative.");
    if (parameters.aberration < 0 || parameters.aberration > 1) throw new RangeError("Chromatic aberration must be between 0 and 1.");
    if (parameters.press < 0 || parameters.press > 1) throw new RangeError("Press amount must be between 0 and 1.");
    if (parameters.finger[3] > 0 && parameters.finger[2] <= 0) throw new RangeError("Finger highlight radius must be positive when finger lighting is enabled.");
    if (parameters.sheen[0] > 0 && parameters.sheen[1] <= 0) throw new RangeError("Sheen distance must be positive when sheen is enabled.");
    if (parameters.bleed[0] > 0 && parameters.bleed[1] <= 0) throw new RangeError("Bleed distance must be positive when bleed is enabled.");
  }

  private validateShapes(shapes: readonly GlassShape[]): void {
    if (shapes.length > 16) throw new RangeError("A renderer supports at most 16 glass shapes.");
    for (const [index, shape] of shapes.entries()) {
      const values = [shape.x, shape.y, shape.halfWidth, shape.halfHeight,
        ...(shape.corners ?? [18,18,18,18]), shape.cornerSmoothing ?? 0.8,
        shape.presence ?? 1, ...(shape.tint ?? [0,0,0,0])];
      if (!values.every(Number.isFinite)) throw new TypeError(`Shape ${index} contains a non-finite value.`);
      if (shape.corners && shape.corners.length !== 4) throw new RangeError(`Shape ${index} must provide exactly four corner radii.`);
      if (shape.tint && shape.tint.length !== 4) throw new RangeError(`Shape ${index} tint must be RGBA.`);
      if (shape.halfWidth <= 0 || shape.halfHeight <= 0) throw new RangeError(`Shape ${index} dimensions must be positive.`);
      if ((shape.corners ?? []).some(v => v < 0)) throw new RangeError(`Shape ${index} corner radii cannot be negative.`);
      if ((shape.cornerSmoothing ?? 0.8) < 0 || (shape.cornerSmoothing ?? 0.8) > 1) throw new RangeError(`Shape ${index} corner smoothing must be between 0 and 1.`);
      if ((shape.presence ?? 1) < 0 || (shape.presence ?? 1) > 1) throw new RangeError(`Shape ${index} presence must be between 0 and 1.`);
      if (shape.tint && (shape.tint[3] < 0 || shape.tint[3] > 1)) throw new RangeError(`Shape ${index} tint alpha must be between 0 and 1.`);
    }
  }

  private readonly onContextLost = (event: Event): void => {
    event.preventDefault();
    this.contextLost = true;
  };

  private readonly onContextRestored = (): void => {
    // WebGL object handles are invalid after restoration. Recreate the renderer instead
    // of pretending the old program/texture/VAO are usable.
    this.contextLost = true;
  };

  private assertAlive(): void { if (this.disposed) throw new Error("Renderer has been disposed."); }
}
