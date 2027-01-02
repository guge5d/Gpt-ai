export type RGBA = readonly [number, number, number, number];

export interface GlassShape {
  /** Centre in CSS pixels, relative to the canvas top-left. */
  x: number;
  y: number;
  /** Half extents in CSS pixels. */
  halfWidth: number;
  halfHeight: number;
  /** Corner radii: top-left, top-right, bottom-right, bottom-left. */
  corners?: readonly [number, number, number, number];
  /** 0 is circular; 1 is the upstream continuous-corner profile. */
  cornerSmoothing?: number;
  /** 0..1 shape coverage and tint influence. */
  presence?: number;
  tint?: RGBA;
}

export interface GlassParameters {
  lensing: number;
  depth: number;
  aberration: number;
  highlight: number;
  brightness: number;
  saturation: number;
  shadow: number;
  press: number;
  bend: readonly [number, number, number, number];
  face: readonly [number, number];
  glow: readonly [number, number, number, number];
  rim: readonly [number, number, number, number];
  edge: readonly [number, number, number, number];
  light: readonly [number, number];
  hair: readonly [number, number, number, number];
  sheen: readonly [number, number, number, number];
  bleed: readonly [number, number, number, number];
  bleedColor: number;
  drop: readonly [number, number, number];
  ring: readonly [number, number, number, number];
  finger: readonly [number, number, number, number];
  melt: number;
  tintFade: number;
}

export const defaultGlassParameters: GlassParameters = {
  lensing: 1, depth: 18, aberration: 0.035, highlight: 1,
  brightness: 0, saturation: 1, shadow: 1, press: 0,
  bend: [10, 3, 0.12, 8], face: [1, 0],
  glow: [0.28, 0.16, 0.08, 16], rim: [0.34, 0.22, 0.08, 0.7],
  edge: [0.65, 1.8, 1.6, 1.5], light: [0, -1],
  hair: [0.18, 0.35, 0.55, 0.35], sheen: [0.18, 12, 0.08, 0.5],
  bleed: [5, 12, 0.12, 0.04], bleedColor: 1,
  drop: [0.18, 12, 4], ring: [0.08, 1, 1, 3],
  finger: [0, 0, 48, 0], melt: 8, tintFade: 10
};

export interface RendererOptions {
  /** A source image/canvas/video/bitmap covering the whole canvas. */
  backdrop: CanvasImageSource;
  shapes: readonly GlassShape[];
  parameters?: Partial<GlassParameters>;
  /** Pixel ratio cap. Defaults to 2 to avoid excessive fill-rate cost. */
  maxPixelRatio?: number;
}
