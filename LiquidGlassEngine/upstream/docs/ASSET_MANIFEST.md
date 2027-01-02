# Upstream media asset manifest

The upstream source tree at `a4af30e0cf0368ba7e3ebb3ea2bb7dae03b87d03` contains 109 blob entries. The migration preserves 76 non-gallery source/build/test/documentation entries (including the Gradle wrapper JAR) under `upstream/`.

The remaining 33 binary files are documentation/demo media. They are not runtime dependencies of the Kotlin engine and were not copied into this repository to avoid adding roughly 30 MB of video/image payload to the source migration. Their original locations remain available in the upstream repository.

## Omitted documentation videos and animated previews

- `docs/films/demo.mp4`, `docs/films/demo.webp`
- `docs/films/lens.mp4`, `docs/films/lens.webp`
- `docs/films/merge.mp4`, `docs/films/merge.webp`
- `docs/films/morph.mp4`, `docs/films/morph.webp`
- `docs/films/scroll.mp4`, `docs/films/scroll.webp`
- `docs/films/tune.mp4`, `docs/films/tune.webp`

## Omitted documentation screenshots

- `docs/images/controls.png`
- `docs/images/extend.png`
- `docs/images/melt.png`
- `docs/images/panel.png`
- `docs/images/playground.png`
- `docs/images/presets.png`
- `docs/images/scroll-hard.png`
- `docs/images/scroll-soft.png`
- `docs/images/technique-mesh.png`
- `docs/images/technique-plain.png`
- `docs/images/technique-shader.png`
- `docs/images/tune-aberration.png`
- `docs/images/tune-angle.png`
- `docs/images/tune-brightness.png`
- `docs/images/tune-depth.png`
- `docs/images/tune-frosting.png`
- `docs/images/tune-highlight.png`
- `docs/images/tune-lensing.png`
- `docs/images/tune-saturation.png`
- `docs/images/tune-shadow.png`
- `docs/images/views.png`

Upstream source and documentation: https://github.com/MrFruitDude/liquid-glass/tree/a4af30e0cf0368ba7e3ebb3ea2bb7dae03b87d03
