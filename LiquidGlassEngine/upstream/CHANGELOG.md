# Changelog

This project follows [semantic versioning](https://semver.org). Before 1.0 the API may change with a new minor version.

## 0.3.0

- The lens has the curve that was measured, the profile of a quarter circle, in place of an S curve. All presets look a little
  different: the bend is strongest at the very edge and runs out more slowly.
- `Glass.control`, the measured glass of a control panel, also as `GlassEffect.Style.Control` for views.
- `Modifier.glassInk` for signs that are made of the glass below them.
- Continuous corners by the measured formula. Bend and light run straight towards one point in each.
- New in `GlassParameters`: `outsideAmount`, `outsideShare`, `outsideFade`, `rimSpread`, `rimTint`, `sheen`, `sheenWidth`,
  `hairlineFacing`. Gone: `refractionHold`. The bend no longer has a limit on small panes.

## 0.2.0

- Glass melts by a new formula: later than before, at half the spacing, and without swelling where shapes overlap.
- Pieces with different tints melt into one shape, and each keeps its tint.
- Glass that comes grows out of its neighbour, which swells and leans towards it. Pieces that make room move there, and content
  goes with its glass, also when it leaves.
- The default spacing is 8 dp instead of 10. `GlassEffectContainer(animationSpec)` may be null, which is the default.
- `GlassField.meltOf` is gone: give the spacing itself. `GlassUniforms.material` no longer takes a tint, `shapes` and `path` do.
- Films in the README, and `FilmsTest`, which makes them.

## 0.1.0

The first version: `glassEffect`, `GlassEffectContainer`, IDs, unions and transitions, glass buttons, edge effects, tuning, presets
and defaults for Compose; `GlassView`, `GlassContainerView` and `GlassSurfaceView` for views; the shaders as plain files.
