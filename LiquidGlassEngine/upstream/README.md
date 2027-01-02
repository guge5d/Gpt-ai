# Liquid Glass for Android

Glass that bends what lies behind it: a lens along the edge, a bright rim, colours that part a little, shapes that melt into
each other and answer a finger. For Jetpack Compose and for plain views, from Android 7 on.

The API follows the one of SwiftUI in names and order of use, so that code and habits carry over. The library is inspired by
the look and the API of Apple's Liquid Glass. It is not made by Apple, has nothing to do with Apple, and contains nothing of
theirs.

[![Demo: glass merges, morphs, bends text, is tuned, and floats over a list](docs/films/demo.webp)](docs/films/demo.mp4)

[Watch the demo in full size](docs/films/demo.mp4)

```kotlin
GlassScene(background = { Photo() }, modifier = Modifier.fillMaxSize()) {
  Text("Hello", Modifier.glassEffect().padding(16.dp))
}
```

## Watch it

Each links to the film in full size.

| | |
|---|---|
| [![Two buttons come together and part](docs/films/merge.webp)](docs/films/merge.mp4) | [![Buttons come out of a button and go back](docs/films/morph.webp)](docs/films/morph.mp4) |
| Two buttons become one, and each keeps its tint | Buttons come out of a button and go back into it |
| [![A pane of glass is dragged over text](docs/films/lens.webp)](docs/films/lens.mp4) | [![Glass over a list that scrolls](docs/films/scroll.webp)](docs/films/scroll.mp4) |
| A pane that is pressed and dragged over text | Over a list that scrolls, with a press |

The films are drawn frame by frame by the library itself, as Android 15 draws it in the tests, not recorded on a phone.

## Tune it

`Glass` is a value. Start from a preset and turn what you like, in any order. Every setting is a plain number, 0 is off, and an
animated number does as well.

```kotlin
Glass.regular
    .aberration(0.1f)
    .lensing(1.2f)
    .depth(18.dp)
    .frosting(7.dp)
    .highlight(1f, angle = 60f)
    .saturation(1.25f)
    .tint(Color.Blue.copy(alpha = 0.4f))
    .interactive()
```

| Setting | What it does | Range | `regular` | `clear` |
|---|---|---|---|---|
| `aberration` | red and blue part where the edge bends | 0 to 0.5 | 0.06 | 0.06 |
| `lensing` | how strongly the edge bends | 0 to 2 | 1 | 1 |
| `depth` | how far in the bent edge reaches | 0 to 40 dp | 20 dp | 20 dp |
| `frosting` | blur of what is behind | 0 to 30 dp | 5 dp | 4.7 dp |
| `highlight` | the bright rim; `angle` is where the light comes from, in degrees | 0 to 2 | 1, 90° | 1, 90° |
| `brightness` | light added or taken | -1 to 1 | 0 | 0 |
| `saturation` | of the colours behind; 0 is grey, 1 as they are | 0 to 2 | 1.2 | 1.25 |
| `shadow` | around the glass | 0 to 2 | 1 | 0 |
| `pressGrowth` | how much `interactive()` glass grows under a finger | 0 to 2 | 1 | 1 |

[![Each setting goes up and down](docs/films/tune.webp)](docs/films/tune.mp4)

Low, default and high (the first three with `frosting(1.dp)`, to show what the edge does):

| | |
|---|---|
| `aberration` | ![aberration](docs/images/tune-aberration.png) |
| `lensing` | ![lensing](docs/images/tune-lensing.png) |
| `depth` | ![depth](docs/images/tune-depth.png) |
| `frosting` | ![frosting](docs/images/tune-frosting.png) |
| `highlight` | ![highlight](docs/images/tune-highlight.png) |
| `highlight` angle | ![angle](docs/images/tune-angle.png) |
| `brightness` | ![brightness](docs/images/tune-brightness.png) |
| `saturation` | ![saturation](docs/images/tune-saturation.png) |
| `shadow` | ![shadow](docs/images/tune-shadow.png) |

![The presets over a picture](docs/images/presets.png)

**Presets:** `Glass.regular`, `Glass.clear`, `Glass.control`, `Glass.frosted`, `Glass.crystal`, `Glass.prism`, and `Glass.identity` for none.

`Glass.control` is the glass of a control panel, by numbers measured px by px on a running system: a strong bend, no parting of
colours, a rim that takes on the glass's own colour. It is made for a darkened screen. Darken what lies around it, not what is seen
through it, as the page "Panel" of the sample does. Grey signs on it are made of the glass itself:

```kotlin
Box(Modifier.glassEffect(Glass.control, Circle).size(76.dp)) {
  Icon(Next, null, Modifier.glassInk(Glass.control))     // the glass below, a little brighter and with more colour
}
```

<img src="docs/images/panel.png" width="300" alt="A control panel of glass over a darkened picture">

**For a whole app, or a part of it:**

```kotlin
ProvideGlassStyle(Glass.clear.aberration(0.1f)) {
  App()       // glassEffect() and GlassButton without a glass of their own take this one
}
```

**Every single number** is in `GlassParameters`: `Glass.clear.parameters { copy(rimWidth = 1.5f, hairline = 0f) }`. To go from one
look to another there is `lerp(Glass.clear, Glass.prism, t)`.

**Playground:** the sample app has a slider for each setting over pictures that can be changed, with presets, reset, before and
after, and a button that copies the Kotlin code. `./gradlew :sample:installDebug`

<img src="docs/images/playground.png" width="300" alt="The playground of the sample app">

## Install

The library is not published yet. Until then, build it: `./gradlew publishToMavenLocal`, then

```kotlin
repositories { mavenLocal() }

dependencies {
  implementation("io.github.mrfruitdude.liquidglass:liquid-glass-compose:0.3.0")   // Jetpack Compose
  implementation("io.github.mrfruitdude.liquidglass:liquid-glass-views:0.3.0")     // plain views
}
```

## What is behind the glass

SwiftUI knows what lies behind a view. Android does not tell, so it has to be said once. `GlassScene` does it, or by hand:

```kotlin
val backdrop = rememberGlassBackdrop()
Box {
  Feed(Modifier.glassBackdrop(backdrop))                      // seen through the glass; may scroll, play and change
  CompositionLocalProvider(LocalGlassBackdrop provides backdrop) {
    Toolbar(Modifier.glassEffect())                           // must not be inside of the feed
  }
}
```

For a wallpaper or any other fixed picture, `rememberGlassBackdrop(picture)` is much less work, most of all before Android 13.

## The lens

All glass that could be measured bends what is behind it by one curve, the profile of a quarter circle. At depth `d` it shows what
lies this much further in:

```
strength * (1 - sqrt(1 - (1 - d / depth)^2))
```

| Measured | Strength | Depth |
|---|---|---|
| Control panel, panes of any size | 60 dp | 20 dp |
| A sheet that covers the screen | 44 dp | 20 dp |
| Round button in a bar | 24.5 dp | 12 dp |

Every preset uses this curve. `regular` and `control` have the first row, and `clear` has 35 dp over 20 dp, which was fitted to a
picture and not measured in the same way. In `GlassParameters` they are `refractionAmount` and `depth`.

## How glass meets glass

Put pieces that belong together in one `GlassEffectContainer(spacing = 20.dp)`. What they then do was measured on a current desktop
system, shape and motion alike, and follows those numbers:

- **They reach for each other.** Edges that lie opposite stretch out when they are closer than the spacing, and touch at half of
  it. The spacing is 8 dp unless you say otherwise. A row whose gaps are at least half the spacing stays apart at rest.
- **They do not swell.** How far two edges melt depends on how much they face each other. Pieces that lie over each other keep their
  outline, where a plain metaball would bulge.
- **Tints stay with their own shape** and fade out within 10 dp beyond it. Glass of another kind, regular beside clear, never melts.
- **What comes grows out of its neighbour**, if that is within the spacing. The neighbour swells and leans over, then lets go. If it
  has to make room anyway, both part at once. What goes returns the same way, with what was on it.
- **What comes alone** appears a fifth larger and settles.

`animationSpec` replaces all of this motion by one of yours. The formula is in
[shapes.glsl](core/src/main/resources/io/github/mrfruitdude/liquidglass/shaders/shapes.glsl), the motion in
[GlassMotion.kt](core/src/main/kotlin/io/github/mrfruitdude/liquidglass/GlassMotion.kt), and the tests hold both to the measured values.

`GlassContainerView` melts in the same way, but does not animate what comes and goes.

## Side by side

| SwiftUI | Here |
|---|---|
| `.glassEffect()` | `Modifier.glassEffect()` |
| `.glassEffect(.regular.tint(.blue).interactive())` | `Modifier.glassEffect(Glass.regular.tint(Color.Blue).interactive())` |
| `.glassEffect(in: .rect(cornerRadius: 16))` | `Modifier.glassEffect(shape = RoundedRectangle(16.dp))` |
| `.glassEffect(.clear, in: .circle)` | `Modifier.glassEffect(Glass.clear, Circle)` |
| `GlassEffectContainer(spacing: 20) { }` | `GlassEffectContainer(spacing = 20.dp) { }` |
| `@Namespace var ns` | `val ns = rememberGlassNamespace()` |
| `.glassEffectID("play", in: ns)` | `.glassEffectID("play", ns)` |
| `.glassEffectUnion(id: 1, namespace: ns)` | `.glassEffectUnion(1, ns)` |
| `.glassEffectTransition(.materialize)` | `.glassEffectTransition(GlassEffectTransition.materialize)` |
| `.buttonStyle(.glass)` | `GlassButton(onClick) { }` |
| `.buttonStyle(.glassProminent)` | `GlassButton(onClick, style = GlassButtonStyle.Prominent) { }` |
| `.buttonStyle(.glass(.clear))` | `GlassButton(onClick, style = GlassButtonStyle(Glass.clear)) { }` |
| `.scrollEdgeEffectStyle(.soft, for: .top)` | `.scrollEdgeEffectStyle(ScrollEdgeEffectStyle.soft, setOf(Edge.Top), 80.dp)` |
| `.backgroundExtensionEffect()` | `.backgroundExtensionEffect()` |

| UIKit | Here |
|---|---|
| `UIVisualEffectView(effect: UIGlassEffect(style: .regular))` | `GlassView(context).apply { effect = GlassEffect(GlassEffect.Style.Regular) }` |
| `effect.tintColor`, `effect.isInteractive` | `GlassEffect(style, tintColor, isInteractive)` |
| `UIGlassContainerEffect`, `spacing` | `GlassContainerView(context).apply { spacing = 20f }` |
| `view.cornerConfiguration = .capsule()` | `view.cornerConfiguration = CornerConfiguration.capsule()` |

```swift
GlassEffectContainer(spacing: 40) {
  HStack(spacing: 12) {
    Image(systemName: "plus").frame(width: 64, height: 64)
      .glassEffect(.regular.interactive())
      .glassEffectID("plus", in: ns)
    if more {
      Image(systemName: "play").frame(width: 64, height: 64)
        .glassEffect(.regular.interactive())
        .glassEffectID("play", in: ns)
    }
  }
}
```

```kotlin
GlassEffectContainer(spacing = 40.dp) {
  Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Icon(Plus, null, Modifier
        .glassEffect(Glass.regular.interactive())
        .glassEffectID("plus", ns)
        .size(64.dp))
    if (more) {
      Icon(Play, null, Modifier
          .glassEffect(Glass.regular.interactive())
          .glassEffectID("play", ns)
          .size(64.dp))
    }
  }
}
```

<img src="docs/images/melt.png" width="300" alt="Shapes that melt together, and unions"> <img src="docs/images/controls.png" width="300" alt="Buttons in three styles">

What differs:

- **Order.** SwiftUI wraps what is written before; a Compose modifier wraps what follows. So the glass is written before the size
  and the padding that it is to cover. `glassEffectID` and its kin still follow `glassEffect`.
- **`in`** is a word that Kotlin keeps for itself. The shape is the second parameter, called `shape`, and a namespace is just given.
- **No `withAnimation`.** Glass that comes, goes or makes room in a container moves by itself, or by the container's `animationSpec`.
- **Edges need a length.** `scrollEdgeEffectStyle` takes how far bars reach over the content.

Not there: light and dark versions of the regular glass that follow what is behind it, automatic colours for the words on it,
corners concentric to the ones around them (`containerConcentric`), animations of content between two contents of one ID, bars and
other system parts that turn to glass by themselves.

## How it is drawn

| Android | Way | Bend and blur | Colours part | Melting | Bleed | Light, tint, shadow |
|---|---|---|---|---|---|---|
| 13 and later (API 33) | AGSL shader as a `RenderEffect` over the content | yes | yes | yes | yes | yes |
| 12 (31, 32), live content | the content, small and blurred, and its edge in up to 144 moved pieces | yes | at the rim | yes | no | yes, no ring shadow |
| 10, 11 (29, 30), live content | the same; the blur comes from drawing it small | yes, a little coarser | at the rim | yes | no | yes, no ring shadow |
| 10 to 12, fixed picture | the picture, blurred once, over triangles (`drawVertices`) | yes | at the rim | yes | no | yes, no ring shadow |
| 7 to 9 (24 to 28) | a translucent pane with a bright line | no | no | shape only | no | tint and light |

Edge effects: the blur of `scrollEdgeEffectStyle` and `backgroundExtensionEffect` needs Android 12. Before that the content fades,
and the mirrored copies are sharp.

At corners that are bent very strongly, as those of `prism`, the pieces before Android 13 leave small marks.

Shader, triangles and plain pane, each with `clear`, `regular` and `prism`:

![Shader](docs/images/technique-shader.png)
![Mesh](docs/images/technique-mesh.png)
![Plain](docs/images/technique-plain.png)

**The whole look before Android 13**, over a fixed picture: `GlassSurfaceView` (glass that moves, on a surface of its own) and
`StillGlass.render` (once, into a bitmap) run the same shader with OpenGL ES 3.

### What has been tested

The tests draw real windows with Robolectric's native graphics: the shader as Android 15, the triangles and pieces as Android 12 and
13. They open every page of the sample as Android 8, 9 and 10 too. The pictures here come from those tests. The GLSL shaders are
checked with glslang and have been drawn in a browser.

**Nothing of this release has run on a phone yet.** In particular:

- The shader as Android 13 and 14 was only compiled in part, because Robolectric lacks a function there that real devices have. A
  device that does not take the shader gets the triangles.
- The OpenGL ES classes (`GlassSurfaceView`, `StillGlass`) and the way of Android 10 and 11 have been compiled, not looked at.
- There are no measurements of speed.

### Using it well

- Few pieces of glass at once, and those that belong together in one `GlassEffectContainer`: that is one drawing for all of them.
- Glass over live content is drawn again in every frame of the window, over a fixed picture only when something changed.
- `Glass.clear` over a bright picture is hard to read on. Darken the picture a little, or take `Glass.regular`.
- Glass must not lie inside its own backdrop. It is drawn plainly then.

## Without Android

`core` is plain Kotlin and has the shapes, the lens and the light with no Android in it. Its shaders are
[plain files](core/src/main/resources/io/github/mrfruitdude/liquidglass/shaders) for GLSL ES 3.00 / WebGL 2 and AGSL, with a word on
every uniform; the settings above have the same names there (`uAberration`, `uLensing`, `uDepth`, ...). See
[docs/shaders.md](docs/shaders.md).

## Modules

| | |
|---|---|
| `core` | shapes, distance fields, lens, light, meshes and shaders. Plain Kotlin |
| `engine` | draws glass on an Android canvas or with OpenGL ES. What `compose` and `views` share |
| `compose` | the API above for Jetpack Compose |
| `views` | `GlassView`, `GlassContainerView`, `GlassSurfaceView` |
| `sample` | the playground and a page for every part of the API |

Build with JDK 17: `./gradlew :core:test testDebugUnitTest :sample:assembleDebug`

## Licence

[MIT](LICENSE). Parts of the code carry over earlier work, copyright (c) 2026 Starbright Lab., under the same licence.

Apple, SwiftUI, UIKit and Liquid Glass are names of Apple Inc. They are used here only to say what this library is inspired by.
