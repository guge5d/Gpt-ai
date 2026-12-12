# AetherForge 0.3 — Deterministic World Core

This module is the first production-oriented foundation for AetherForge's streamed world.

## World rules
- A world is identified by a 64-bit seed. The seed is stored as a world identity, not baked terrain content.
- Terrain, climate, biome blending and vegetation are pure functions of (seed, global coordinates). Chunk borders therefore match exactly and every client gets the same result.
- The initial playable region is a fixed 1 km × 1 km core. Approaching its soft boundary requests surrounding chunks; generation is deterministic and can be repeated after process restart.
- Chunk coordinates are integer grid coordinates. Never seed a chunk from its load order or frame time.
- Terrain uses multi-scale value noise with domain warping and smooth biome/climate fields. No abrupt biome or slope transitions.
- Mesh density is selected by distance LOD. Vegetation uses deterministic candidate points, slope/altitude/climate filters and stable per-candidate IDs.

## Performance direction
The core deliberately separates generation from rendering. A bounded worker queue can generate chunks off the render thread. The renderer should consume immutable chunk snapshots, use frustum/occlusion culling, LOD, instancing, texture arrays/virtual texturing and GPU-compressed mipmapped assets (ASTC where supported, ETC2 fallback). Do not upload or regenerate all world geometry each frame.

## Build
Run `gradle test` from this directory. This is a JVM world-generation module; it is not yet the Android APK or the final renderer.
