# Liquid Glass Engine — WebGL 2 adapter

This package is the browser backend for the independent Liquid Glass Engine tree. It reuses the upstream measured optical model (shape field, lensing, chromatic aberration, rim, sheen, bleed and shadow) and exposes a TypeScript API.

## Current adapter boundary

- WebGL 2 only; WebGL 1 is not advertised as a fallback.
- One glass shape per renderer instance in this initial adapter.
- The backdrop is an explicit `CanvasImageSource` (image, canvas, video or bitmap). It must be loaded and same-origin or CORS-enabled.
- The adapter does not capture arbitrary DOM. DOM capture requires a separately selected snapshot provider and must be an explicit integration rather than hidden behaviour.
- Canvas dimensions are DPR-aware and capped at 2 by default. Call `resize()` after layout changes.
- `dispose()` releases GPU resources. Call it when the owning view unmounts.

## Use

```ts
import { LiquidGlassRenderer } from "@guge5d/liquid-glass-webgl";

const renderer = new LiquidGlassRenderer(canvas, {
  backdrop: backdropCanvas,
  shapes: [{
    x: 180, y: 120, halfWidth: 130, halfHeight: 54,
    corners: [26, 26, 26, 26],
    cornerSmoothing: 0.82,
    tint: [0.8, 0.9, 1, 0.08]
  }]
});

renderer.render();
renderer.update({ parameters: { lensing: 1.25 } });
renderer.resize();
renderer.dispose();
```

## Build

Requires Node.js 20+ and npm. Run `npm install`, then `npm run typecheck` and `npm run build`.

The Android Gradle modules remain separate and unchanged under `upstream/`. This package is an additive browser backend, not a replacement for the Android/AGSL, Compose or Views APIs.
