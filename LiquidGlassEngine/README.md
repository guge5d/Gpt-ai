# Liquid Glass Engine

Independent engine workspace migrated from [MrFruitDude/liquid-glass](https://github.com/MrFruitDude/liquid-glass), pinned to upstream commit `a4af30e0cf0368ba7e3ebb3ea2bb7dae03b87d03` (0.3.0 line).

## Backends

| Backend | Location | State |
|---|---|---|
| Shared optical core | `upstream/core` | Upstream Kotlin geometry, parameters, motion and shader sources preserved |
| Android OpenGL ES | `upstream/engine` | Upstream implementation preserved |
| Jetpack Compose | `upstream/compose` | Upstream implementation preserved |
| Android Views | `upstream/views` | Upstream implementation preserved |
| AGSL | `upstream/core/src/main/resources` | Upstream AGSL shader sources preserved |
| WebGL 2 | `engine-webgl` | New TypeScript browser adapter; one shape per renderer in this first integration |

The WebGL adapter currently takes an explicit canvas/image/video/bitmap backdrop. It does not claim automatic DOM capture. Multiple shape batching, lifecycle recovery after context loss, browser visual regression tests, and AGSL/Compose parity tests remain follow-up work.

## Upstream provenance and license

Upstream source is retained under `upstream/` with original relative paths. Copyright headers and the upstream MIT license are preserved in `upstream/LICENSE`. The original upstream docs' large video and image gallery assets are not duplicated in this source-only import; the upstream README and docs remain the canonical source for those media files.

- Upstream: https://github.com/MrFruitDude/liquid-glass
- Imported revision: `a4af30e0cf0368ba7e3ebb3ea2bb7dae03b87d03`
- New WebGL adapter: `engine-webgl/`

## Scope note

This is a source migration and additive WebGL implementation, not a claim that all backends have been compiled or visually verified on real devices. See the repository change history and stage reports for verified status.
