# Public API reference

Concise reference for the public Kotlin API in `com.lvgl.android`, updated for
**v1.5.1**. It documents only what exists in
`lvgl-android/src/main/java/com/lvgl/android/` — internal helpers such as the
accessibility node provider are deliberately not listed. For a step-by-step
walkthrough see [quickstart.md](quickstart.md); for the architecture and trade
offs see [README.md](../README.md); for using these APIs inside an ordinary
Android app see [interop.md](interop.md).

Visibility notes: classes that apps are expected to subclass are marked
`abstract`/`open`; constructors and methods shown are public unless noted.

## activity

### `LvglActivity` (abstract)

Base class for every LVGL-rendered screen. It owns the root layout and
`LvglSurfaceView`, initializes the process-wide engine, applies the Material
theme, forwards touch events and re-asserts its screen id in `onResume()`.
Subclasses implement `onCreateLvgl()` and must **not** call `setContentView()`.
Protected hooks: `setLvglScreen(screenId)`, `immersiveMode`,
`applyImmersiveMode()`. Open callbacks: `onLvglThemeChanged(theme)`,
`onLvglMetricsChanged(metrics)`. The companion `screenResolver` maps native
screen ids to activity classes for navigation.

```kotlin
class MyActivity : LvglActivity() {
    override fun onCreateLvgl() { setLvglScreen(0) }
}
```

### `LvglActivity.screenResolver` (companion property)

`var screenResolver: ((Int) -> Class<*>?)?` — maps a native screen id to the
activity that hosts it. Set it before `super.onCreate()`.

```kotlin
LvglActivity.screenResolver = { screenId -> if (screenId == 1) DetailActivity::class.java else null }
```

### `setupAccessibility()` / `AccessibilitySetup`

Top-level extension `LvglActivity.setupAccessibility()` that wires
`LvglAccessibilityManager`, `LvglFocusNavigation` and `LvglScreenReader`, and
returns an `AccessibilitySetup(manager, focusNavigation)` holder.

```kotlin
val setup = setupAccessibility()
```

## engine

### `LvglEngine`

Process-wide singleton that owns the native LVGL engine. Activities bind a
display with `initDisplay(owner, surface, width, height, dpi)` and release it
with `deinitDisplay(owner)`; the engine itself outlives activities. Also exposes
`initialized`, `initialize()`, `resume()`, `pause()`, `shutdown()`, `onTouchEvent()`,
`applyTheme()`, `setScreen()`, `setStatusText()`, `setBatteryLevel()`,
`setDeviceInfo()`, `isDisplayReady()`, `currentScreen()`, `captureFrame()`,
`lastError()`, `dumpLayoutReport()`, `registerScreen()`, `unregisterScreen()`,
`updateNode()`, `nativeLoadError` and the `screenNavigator` / `uiEventListener`
properties. Since v1.3.0 it also exposes
`applyMotionConfig(values: FloatArray)`, which marshals a `LvglMotionConfig`
snapshot to the native engine (and calls the `nativeSetMotionConfig` JNI
setter). Access it via `LvglEngine.instance`.

`registerScreen(id, title, showBack, fullBleed, json)` takes a `fullBleed` flag:
when true the screen has no status bar and no app bar. Fixed-size content (a
canvas) is centred on both axes, and a text column fills the width within a
16 dp gutter so it cannot run past the screen edge. That is what a watch face,
a game board or a viewfinder needs, and the scaffold would inset it.

`setFrameCallback(callback)` installs a per-frame callback (see
[LvglFrameCallback](#lvglframecallback)); passing `null` clears it.

If `liblvgl_android.so` cannot be loaded, `initialize()` records the reason in
`nativeLoadError` instead of crashing, so an app can show a friendly message.

`captureFrame()` and `dumpLayoutReport()` read live LVGL state, so they are
dispatched to the render thread and wait for it (bounded, two seconds). They are
safe from any thread, including an LVGL-thread callback, which runs them inline
instead of waiting on itself. Both return an empty result when the wait times
out, never a partially written frame or document.

```kotlin
LvglEngine.instance.setStatusText("Ready")
```

### `LvglFrameCallback`

Receives one callback per rendered frame, on the LVGL render thread, with the
real frame delta in milliseconds. Motion driven from it is frame-rate
independent, and it is phase-aligned with the frame it animates — unlike a Kotlin
`Handler` or `Choreographer` loop, which drifts and keeps running when nothing is
on screen.

```kotlin
LvglEngine.instance.setFrameCallback { deltaMs ->
    LvglUi.updateNode(1000, "second", rotationDeg = seconds * 6f)
}
```

The callback is on the path that draws the next frame, so it must return
promptly; marshal Android view work to the UI thread. Installing it is also what
enables `LvglPerformanceMonitor`'s frame statistics, whose sink the engine's
bridge drives before the app callback.

### `LvglEngine.ScreenNavigator` (interface)

Callback bridge used by native LVGL buttons: `navigateTo(screenId)`,
`navigateBack()`, `setBrightness(brightness: Float)`,
`setVolumePercent(percent: Int)`, `toggleDarkMode()` and `captureStill()` (the
last four have default no-op implementations). `LvglActivity` registers its own
navigator automatically; `captureStill()` drives the built-in camera screen's
Capture button and is overridden through `LvglActivity.onCaptureStill()`.

```kotlin
LvglEngine.instance.screenNavigator = object : LvglEngine.ScreenNavigator {
    override fun navigateTo(screenId: Int) { /* ... */ }
    override fun navigateBack() { /* ... */ }
}
```

## ui

### `LvglUi`

Registry of **app-defined screens** built with the Kotlin DSL. A screen is a
tree of [LvglNode]s serialised to JSON and rendered by the native UI kit, so it
follows the Material 3 palette and is covered by the layout lint. App screen ids
start at `LvglUi.APP_SCREEN_BASE` (1000); `0..7` are the built-in screens.

```kotlin
LvglUi.registerScreen(1000, title = "Hello") {
    column {
        label("Hello from Kotlin!", sizeDp = 20)
        button("Tap me") {
            LvglUi.updateNode(1000, "status", text = "Tapped")
        }
    }
}

class HelloActivity : LvglActivity() {
    override fun onCreateLvgl() = setLvglScreen(1000)
}
```

Node callbacks (the trailing lambdas of `button`, `slider`, `toggle`, `checkbox`
and `dropdown`) are invoked on the LVGL thread; [LvglUi.listener] is an
additional screen-level hook. [LvglUi.updateNode] patches text, value, checked
state, visibility, a drawing shape's transform (`rotationDeg`, `pivotX`,
`pivotY`, `scale`) or a label's `color` from any thread.

**Registry ownership.** The registry is process-wide and holds **one tree per
id**: a second `registerScreen(id)` replaces the first, and
`unregisterScreen(id)` drops it for the whole process. Two activities that
register the same id silently replace each other, so a screen id has exactly one
owner. The rule follows from `docs/interop.md`: there is one live
`LvglSurfaceView` per process.

`registerScreen` also takes `fullBleed` (default false): a full-bleed screen has
no status bar and no app bar. Fixed-size content (a canvas) is centred on both
axes; a text column fills the width within a 16 dp gutter.

[LvglUi.screenJson] returns a registered screen's JSON wire format, which is
what the host-side renderer (`native-tests/lvgl_render`) consumes. It lets an app
render its own screen on the host while designing it, instead of round-tripping
through a device.

### `LvglUiScope`

The DSL scope. Containers: `column(card, gapDp, padDp, fill) { ... }`,
`row(card, gapDp, padDp, fill) { ... }`, and
`canvas(widthDp, heightDp, clip, onClick) { ... }`. A container with
`fill = true` grows along its flex parent's main axis and fills its width; use
it on a screen's root column so the screen uses the full content area. Leaves:
`label`, `button`, `slider`, `toggle`, `checkbox`, `progress`, `arc`,
`dropdown`, `divider`, `spacer`. Leaf builders take an optional `id` used by
[LvglUi.updateNode]; `column` and `row` do not. `spacer(grow = true)` expands to
absorb free space in its parent column, pushing later children to the far end;
`spacer(sizeDp)` keeps the fixed gap.

```kotlin
dropdown(listOf("A", "B", "C"), selectedIndex = 0, id = "pick") { index ->
    LvglUi.updateNode(1000, "value", text = "Selected: ${index + 1}")
}
```

### `CanvasScope`

The scope inside `canvas`. A canvas does **not** lay its children out: every
shape is placed by its own dp coordinates with the origin at the canvas's
top-left, which is what dials, gauges and other custom drawings need. Shapes:
`circle`, `rect`, `line`, `arc`, `polygon`, `text`.

Every shape takes `rotationDeg` plus an optional `pivotX`/`pivotY` in **canvas**
dp coordinates, so a hand can be rotated about a point that is not its own
centre. Omit the pivot to rotate a shape about its own centre.

```kotlin
canvas(widthDp = 340, heightDp = 340, id = "face") {
    circle(170f, 170f, 160f,
           fill = LvglPaint.Radial(0x8FBF6A, 0x4A6B2A, 170f, 140f, 200f))
    polygon(points = listOf(170f, 60f, 176f, 170f, 170f, 182f, 164f, 170f),
            fill = LvglPaint.Linear(0xE8E8E8, 0x8A8A8A, 170f, 60f, 170f, 182f),
            pivotX = 170f, pivotY = 170f, id = "sec")
}

// Driven per frame from the app, without rebuilding the screen:
LvglUi.updateNode(1000, "sec", rotationDeg = seconds * 6f)
```

A canvas is input-transparent by default, like every other container: pass
`onClick` to make the whole canvas tappable, and the click arrives as
`LvglUiEvent.Click(nodeId)` even though the individual shapes stay
non-interactive.

A rotated shape is rendered by LVGL into a layer sized to that shape, so its
pivot must lie **inside its own bounds** or the rotated result is clipped.

Inside a canvas, `group(x, y, widthDp, heightDp, id, rotationDeg, pivotX, pivotY, scale, opacity, visible) { ... }`
builds a transformable [LvglNode.Group](#lvgglnode) whose children use group-local
coordinates. A group moves, rotates, scales and fades as one object, so an
assembly such as a die body, pips and numeral animates as a unit. Its pivot is
group-local and defaults to the centre.

### `LvglTimeline` / `LvglTrack`

Native animation data for app screens. Build tracks for translation, rotation,
scale, opacity and discrete visibility, then call
`LvglUi.playAnimation(screenId, timeline)` once. The toolkit interpolates the
timeline on the LVGL render thread and emits `LvglUiEvent.AnimationEnd(tag)` after
the final frame; `LvglUi.cancelAnimations(screenId)` stops it. The app is not
called per frame.

```kotlin
LvglUi.playAnimation(1000, LvglTimeline("roll-1", listOf(
    LvglTrack("die", LvglAnimProperty.ROTATION, -720f, 0f, 30, 800, LvglEasing.OUT_CUBIC),
    LvglTrack("dieFace", LvglAnimProperty.VISIBILITY, 0f, 1f, startMs = 820, durationMs = 0),
)))
```

Tracks run independently; consecutive tracks on the same node and property let a
bounce take over after the first motion completes. `LvglUiEvent.AnimationCancelled`
is delivered when a running timeline is replaced or left before completion.
Screen rebuilds and `ui_reset_app_screen()` cancel timelines silently before
freeing their LVGL objects.

A timeline runs only on the screen that is currently built: playing it for any
other screen id is a no-op. `LvglAnimProperty.SCALE` is **relative to the node's
built scale** (applied = built * track), so a group built at 1.5 that settles at
track value 1.0 lands at 1.5x. With the system animator duration scale at 0 the
final frame is applied at once and one `AnimationEnd` is emitted, with no timer
and no intermediate frames.

The outermost animatable group in a canvas is cached as a snapshot bitmap and
drawn with the image widget's transform [BC-055]; this is transparent to the
app. A nested group with a `VISIBILITY` track stays on the cached path (the
root is re-snapshotted when the visibility flips); a transform or opacity track
on a nested group switches that root to the live layer tree for that timeline.

### Typography and glyph coverage

Text is drawn with the bundled Montserrat subsets, which were generated with
`--range 0x20-0x7F,0xB0,0x2022`. A label can therefore render printable ASCII
(`U+0020`-`U+007E`), the degree sign `U+00B0` and the bullet `U+2022`, and
nothing else: any other character (a middle dot, an em dash, an accented letter)
renders as an empty box. Keep every user-visible string in `strings.xml` and
inside those ranges; `FontCoverageGuardTest` fails the build on a character
outside them. FontAwesome symbols are available through the UI kit's icon
parameters (buttons, chips, list rows), never as label text.

### `LvglNode`

Sealed hierarchy of the supported node types: `Column`, `Row`, `Label`,
`Button`, `Slider`, `Switch`, `Checkbox`, `Progress`, `Arc`, `Dropdown`,
`Divider`, `Spacer`, `Group`, `Canvas`, and the drawing shapes `Circle`, `Rect`,
`Line`, `ArcShape`, `Polygon` and `Text` (all under `LvglNode.Shape`).

`ArcShape` is named separately from `Arc` because `Arc` is the Material radial
gauge; the two are unrelated.

### `LvglPaint`

Fill paints for drawing shapes: `Solid(color, opa)`, `Linear(from, to, x1, y1,
x2, y2)`, `Radial(center, edge, cx, cy, radius)` and
`Conical(from, to, cx, cy, cycles, fromOpa, toOpa)` (a repeating sunburst).
Colours are `0xRRGGBB`; gradient coordinates are in the parent canvas's dp
space.

### `LvglUiEvent` / `LvglUiListener`

Events emitted by app-defined nodes: `Click(nodeId)`, `ValueChanged(nodeId,
value)`, `Toggled(nodeId, checked)`, `Selected(nodeId, index)`,
`AnimationEnd(tag)` and `AnimationCancelled(tag)`.
`LvglUi.listener` receives them with the screen id. `LvglUiEventReceiver` is the
lower-level interface (`onUiEvent(screenId, nodeId, type, value)`) that the
engine installs for node dispatch.

### `LvglButtonStyle`

Button variants used by the DSL and the native kit: `FILLED`, `TONAL`,
`OUTLINED` and `TEXT`.

## view

### `LvglSurfaceView` (open)

`SurfaceView` that hosts the LVGL render surface. It binds its surface to the
shared engine on `surfaceChanged`, rebinds on recreation, and forwards
`MotionEvent`s to `LvglEngine.instance.onTouchEvent()` (actions: 0 = down, 1 = up,
2 = move). Public lifecycle methods: `onResume()`, `onPause()`, `destroy()`.
Since v1.2.0 it also overrides `getAccessibilityNodeProvider()` to expose
virtual TalkBack nodes for `LvglUi` app screens (ids ≥ 1000); see
[accessibility.md](accessibility.md).

It is a normal view: host it in a plain Activity/Fragment layout or a Compose
`AndroidView`, forwarding the lifecycle methods above. Only one display is live
at a time. [interop.md](interop.md) has the recipes.

```kotlin
val view = LvglSurfaceView(context)
view.setPreferredFrameRate(120f)   // request a rendering rate (API 30+)
```

Public methods: `onResume()`, `onPause()`, `destroy()`,
`setPreferredFrameRate(hz)`.

`setPreferredFrameRate(hz)` asks the compositor for the rendering layer's rate
(`Surface.setFrameRate`, `FRAME_RATE_COMPATIBILITY_DEFAULT`). `0` means "no
preference"; values are clamped to 0-240 and re-applied when the surface is
recreated. It is a request: the display controller decides, and
`LvglMotionConfig` reports the rate the panel actually runs at. [BC-044]

### `LvglSurfaceViewWithGestures` (open)

Drop-in replacement for `LvglSurfaceView` that runs an `LvglInputProcessor`
on every touch (raw events still reach LVGL) and exposes the last detected
gesture.

```kotlin
val view = LvglSurfaceViewWithGestures(context)
val last: Gestures? = view.getLastGestureResult()
```

## theme

### `MaterialTheme`

Singleton that resolves the Material 3 tonal palette for the app, following the
system dark/light mode and (on API 31+) Material You dynamic colors. Exposes
`isDarkMode`, `useDynamicColors`, `primaryColor`, `secondaryColor`,
`surfaceColor`, `onSurfaceColor`, `backgroundOpacity`, `materialPalette()`,
`initialize(context)`, `onConfigurationChanged(context, config)`,
`setDynamicColors(context, enabled)`, `addListener()`, `removeListener()` and
the nested `OnThemeChangedListener`.

```kotlin
MaterialTheme.instance.initialize(this)
```

### `MaterialPalette`

Object holding the fixed-order Material 3 role indexes (`BACKGROUND`, `SURFACE`,
`PRIMARY`, `ON_PRIMARY`, `ERROR`, … `SIZE`) and the palette factories `light()`,
`dark()` and `dynamic(context, dark)`. The index order is shared with the native
UI kit; do not reorder it.

```kotlin
val primary = MaterialTheme.instance.materialPalette()[MaterialPalette.PRIMARY]
```

### `LvglThemeBridge`

`MaterialTheme.OnThemeChangedListener` that pushes the resolved palette into
LVGL. Use `applyCurrentTheme()` once in non-activity contexts; `LvglActivity`
applies the palette itself.

```kotlin
LvglThemeBridge().applyCurrentTheme()
```

## config

### `DpiManager`

Density and screen-size helper: `getDpi()`, `getDensity()`, `dpToPx()`,
`pxToDp()`, `spToPx()`, `pxToSp()`, `getScreenWidthPx()`,
`getScreenHeightPx()`, `getScreenWidthDp()`, `getScreenHeightDp()`,
`getOrientation()`, `isLandscape()`, `isPortrait()`, `getSizeCategory()`.
`getSizeCategory()` returns the nested `ScreenSize` enum (`SMALL`, `MEDIUM`,
`LARGE`, `EXTRA_LARGE`).

```kotlin
val dpi = DpiManager(this).getDpi()
```

### `DisplayMetricsManager`

Caches density, screen size and orientation and notifies listeners on
configuration changes. Properties: `densityDpi`, `density`, `scaledDensity`,
`screenWidthDp`, `screenHeightDp`, `smallestScreenWidthDp`, `isLandscape`,
`screenWidthPx`, `screenHeightPx`. Methods: `update(context)`,
`onConfigurationChanged(newConfig)`, `addListener()`, `removeListener()`.

```kotlin
val metrics = DisplayMetricsManager(this).apply { update(this@MainActivity) }
```

### `ConfigurationManager`

Computes a `ConfigurationEvent` (orientation, uiMode, screen size, smallest
screen width, font scale and locale flags plus the new `Configuration`) and
notifies `OnConfigurationChangedListener`s.

```kotlin
ConfigurationManager(this).apply { addListener(listener); update(config) }
```

## window

### `MultiWindowManager`

Tracks multiwindow, picture-in-picture and resumed state for an activity:
`isInMultiWindowMode`, `isInPictureInPictureMode`, `isResumed`,
`isMultiWindowSupported()`, `onMultiWindowModeChanged()`,
`onPictureInPictureModeChanged()`, `onResumed()`, `onPaused()` and
`enterPictureInPictureMode(aspectRatio)`.

```kotlin
MultiWindowManager(this).enterPictureInPictureMode()
```

## input

### `LvglInputMethodService` (abstract)

Base class for LVGL keyboards. Implements `InputMethodService` and manages the
engine lifecycle. Subclasses implement `onCreateKeyboardView(): View?` and
optionally override the protected `ownsProcess` (set `true` when the IME runs
in its own process so the engine may be shut down). Helpers:
`getActiveInputConnection()`, `commitText()`, `deleteSurroundingText()`,
`sendKeyDownUp()`.

```kotlin
class MyKeyboard : LvglInputMethodService() {
    override fun onCreateKeyboardView(): View? = LvglSurfaceView(this)
}
```

### `LvglInputProcessor`

Forwards every `MotionEvent` to LVGL and detects gestures alongside it. Returns
the detected `Gestures?` for each event; raw touch is never dropped.

```kotlin
val gesture = LvglInputProcessor(context).processMotionEvent(event)
```

### `GestureFrame`

Framework-free snapshot of one touch event (action, x/y, pointer count,
down/event timestamps and pointer-0/1 coordinates) so gesture logic can be
unit-tested without `MotionEvent`. `GestureRecognizer.handle(frame)` accepts it.

### `GestureRecognizer`

Standalone gesture detector (tap, long press, swipe, pinch, rotate) with a
tunable `Config`. Feed it `MotionEvent`s with `handle(event)`, then read
`consumeLastGesture()`; `reset()` clears the state.

```kotlin
val gesture = GestureRecognizer().handle(event)
```

### `TouchEvent`

Data class describing an LVGL-compatible touch event (action, coordinates,
pointer id/index/count, timestamps, pressure, tool type).

```kotlin
TouchEvent(action = 0, x = 10f, y = 20f, pointerCount = 1, pointerIndex = 0)
```

### `Gestures`

Sealed hierarchy of detected gestures: `Tap(x, y)`, `LongPress(x, y, duration)`,
`Swipe(direction, velocityX, velocityY)`, `Pinch(scaleFactor, centerX, centerY)`,
`Rotate(rotation, centerX, centerY)` and the `Direction` enum (`UP`, `DOWN`,
`LEFT`, `RIGHT`).

```kotlin
when (gesture) {
    is Gestures.Swipe -> handleSwipe(gesture.direction)
    else -> {}
}
```

### `HardwareKeyboardHandler`

Translates hardware/D-pad key events into `KeyCode` callbacks. `processKeyEvent(event)`
returns `true` when it handled the key; the nested `KeyCode` enum covers arrows,
Center, Enter, Backspace, Tab, Escape, Home, End, Page Up/Down, Space and Unknown.

```kotlin
val handler = HardwareKeyboardHandler(this) { code, pressed -> }
```

## launcher

### `LvglLauncherActivity` (abstract)

`LvglActivity` subclass for home-screen apps. Adds app-list helpers
`getDefaultHomeIntent()`, `getAppList()`, `launchApp(packageName)` and declares
package-change callbacks `onAllAppsChanged()`, `onPackageAdded(packageName)`,
`onPackageRemoved(packageName)`, `onPackageChanged(packageName)`.

```kotlin
class MyLauncher : LvglLauncherActivity() {
    override fun onCreateLvgl() { setLvglScreen(0) }
    override fun onAllAppsChanged() {}
    override fun onPackageAdded(packageName: String) {}
    override fun onPackageRemoved(packageName: String) {}
    override fun onPackageChanged(packageName: String) {}
}
```

### `LvglEngine.instance.setLauncherApps` / `launcherAppListener`

Push the installed-app list to the native launcher grid and receive taps:

```kotlin
LvglEngine.instance.setLauncherApps(labels, packages)
LvglEngine.instance.launcherAppListener = LauncherAppListener { pkg ->
    runOnUiThread { launchApp(pkg) }
}
```

`LauncherAppListener` is a fun interface with `onAppSelected(packageName)`; the
callback runs on the LVGL thread, so switch to the UI thread before starting an
activity.

## game

### `LvglGameActivity` (abstract)

`LvglActivity` subclass for games. On Android 11+ it requests the highest
refresh rate at the current resolution twice: as a display mode on the window
(`preferredDisplayModeId`) and as a frame-rate vote on the rendering surface
(`Surface.setFrameRate`). Both are re-issued on `onResume()` and after a surface
recreation. Keeps immersive mode and declares the `onGameLoop(deltaMs: Long)`
callback. `targetFps` is advisory and clamped to 30-144; it does not change the
display mode by itself. Also provides `lockOrientation()` /
`unlockOrientation()`.

The request is advisory: a ROM may keep its own rate (some whitelist apps for
high refresh). Check `dumpsys display`'s `mActiveRenderFrameRate` and the
`LvglMotionConfig` log line to see what the panel actually chose. [BC-044]

```kotlin
class MyGame : LvglGameActivity() {
    override fun onCreateLvgl() { targetFps = 60 }
    override fun onGameLoop(deltaMs: Long) { /* update state */ }
}
```

## camera

### `LvglCameraPreview`

Camera2 preview helper. `open(cameraId = "0")` opens the camera and starts a
repeating preview; with no surface supplied it drains frames into an internal
`ImageReader` so it does not fight LVGL for the window. Call
`startPreview(surface)` **before** `open()` to target a caller-supplied
`Surface` — the sample passes the surface of a native `SurfaceView` composited
above the LVGL screen. `onOpenResult` reports the real open outcome (on the
Camera2 thread), `allCameraIds()` enumerates logical and physical sensors, and
`stopPreview()` / `close()` release the session and device.

Since v1.2.0: `selectPreviewSize(cameraId, target)` picks the available
`YUV_420_888` size whose display aspect best fits the **real sensor/crop**
aspect of `cameraId` (from the active array or last `CaptureResult` crop), not
merely the view aspect; `target` supplies the fallback view aspect when the
sensor aspect is unknown. It stores the selection in `chosenPreviewSize` and
refreshes `displayAspect`. Size/letterbox your surface from `displayAspect`
(section below) instead of stretching it.

Since v1.3.0: the effective display aspect is derived from the sensor active
array (`CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE`) and from the crop
region in a `CaptureResult` callback, so rotation, zoom and camera switching
are reflected without re-probing output sizes:

- `val displayAspect: Float` — the current effective on-screen aspect ratio.
- `fun setDisplayAspectListener(listener: ((aspect: Float, width: Int, height: Int) -> Unit)?)`
  — installs a listener (it is called immediately with the current value), or
  pass `null` to clear it. `width`/`height` are display-oriented (rotated)
  region dimensions. Callbacks arrive on a Camera2 thread: hop to the UI
  thread before touching views.

```kotlin
val preview = LvglCameraPreview(this)
val size = preview.selectPreviewSize("0", Size(width, height))
preview.setDisplayAspectListener { aspect, _, _ ->
    runOnUiThread { fitOverlayToAspect(aspect) }
}
preview.startPreview(surface)
preview.open("0")
```

`captureStillJpeg(onResult)` requests a JPEG still; the callback (off the UI
thread) receives a `StillCaptureResult(jpegBytes, orientationDegrees, cameraId,
imageWidth, imageHeight)` or null. `CaptureNaming.timestampedJpegName(...)`
builds a timestamped file name for saving it.

See [interop.md](interop.md) for the native-overlay pattern.

The `CAMERA` permission is required and must be requested at runtime; denial
leaves the rest of the app usable. See [interop.md](interop.md) for the full
overlay pattern.

## motion

### `LvglMotionConfig`

Reads ROM motion values once and applies them to LVGL scrolling and spring /
window transitions. `LvglActivity` installs it by default on create and on
configuration change; apps can override or disable it. See
[motion.md](motion.md) for the polling details, defaults and traps.

```kotlin
import com.lvgl.android.motion.LvglMotionConfig

val snapshot = LvglMotionConfig.poll(context)
LvglMotionConfig.setOverride(snapshot)   // null resumes polling
LvglMotionConfig.setEnabled(false)       // opt out of default polling/observer
```

| Member | Meaning |
| --- | --- |
| `LvglMotionConfig.poll(context)` | Bounded, single-shot snapshot of `ViewConfiguration`, `Settings.Global` and framework duration values, with fallbacks. |
| `LvglMotionConfig.install(context)` | Poll (or use the override), log the values and push them through `LvglEngine.instance.applyMotionConfig()`. |
| `config.apply()` | Apply an existing snapshot to the native engine. |
| `config.logPolled()` / `config.logApplied()` | Log the polled / applied values at INFO. |
| `LvglMotionConfig.setOverride(config?)` | Pin a snapshot for later installs; `null` resumes device polling. |
| `LvglMotionConfig.setEnabled(enabled)` | Enable or disable default polling and the `Settings.Global` observer. |

The configuration is process-wide, like `LvglEngine`. Never push values into
LVGL widgets directly from the UI thread — `install()` is the single path that
marshals them to the LVGL thread.

## system

### `LvglSystemControl`

Object that applies the dashboard's functional controls to real Android APIs:
`applyBrightness(window, percent)` (1–100), `applyVolumePercent(context, percent)`
(music stream), `batteryLevel(context)` and `isCharging(context)`.

```kotlin
LvglSystemControl.applyBrightness(window, 80)
```

### `LvglDeviceInfo`

Collects the real device facts shown on the dashboard map. `collect(context)`
returns a `Facts` data class (manufacturer, model, soc, memory, storage,
display, androidVersion, cameras, sensors, modem, audio, usb, network,
bluetooth, batteryTech, plus the camera/sensor `ProbeStatus`); `socMarketingName(hardware)`
maps platform ids to marketing names and `formatSize(bytes)` formats sizes.

```kotlin
val facts = LvglDeviceInfo.collect(this)
```

## util

### `LvglLog`

Thin wrapper over `android.util.Log` with a configurable `level` and `d()`, `i()`,
`w()`, `e()` overloads.

```kotlin
LvglLog.d(TAG, "engine ready")
```

## navigation

### `LvglNavigation`

Screen back-stack helper: `pushScreen()`, `popScreen()`, `getBackStack()`,
`clearStack()`, `setMainActivity()`, `getMainActivity()`, `navigateTo(activity,
target)` and `navigateBack(activity)`.

```kotlin
LvglNavigation.pushScreen("Dashboard")
```

### `LvglSurfaceView` and `LvglSurfaceViewWithGestures`

Both views report a tap through `performClick()` on `ACTION_UP`, so TalkBack and
`setOnClickListener()` see it; LVGL still does the real hit-testing. Forward
`onResume()` / `onPause()` / `destroy()` from the host lifecycle and host one
live view per process (see [interop.md](interop.md)).

A plain host that renders continuously can call `setPreferredFrameRate(hz)` on
the view to vote for its rate; the vote is dropped when a new surface replaces
the old one unless the host re-issues it.

## accessibility

### `LvglAccessibilityManager`

Wraps the system `AccessibilityManager`: `isEnabled`, `isTouchExplorationEnabled`,
`addListener()`, `removeListener()`, `announce(text)`, `setFocusable()` and
`setContentDescription()`. Listeners are notified via the nested
`OnAccessibilityChangedListener`.

```kotlin
val enabled = LvglAccessibilityManager(this).isEnabled()
```

### `LvglAccessibilityHelper`

Object with `@JvmStatic` stubs `announce(context, text)`, `setFocusable(viewId,
focusable)` and `setContentDescription(viewId, description)`.

```kotlin
LvglAccessibilityHelper.announce(this, "Focused")
```

### `LvglAccessibilityDelegate`

Per-view focus delegate: `dispatchFocusGained(description)` and
`dispatchFocusLost()`.

```kotlin
LvglAccessibilityDelegate(this, "play_button").dispatchFocusGained("Play")
```

### `LvglFocusNavigation`

D-pad/keyboard focus navigation over a list of numeric focus ids:
`addFocusable()`, `removeFocusable()`, `setFocused()`, `getFocused()` and
`handleKeyEvent(keyCode)`. The nested `FocusDirection` enum is `UP`, `DOWN`,
`LEFT`, `RIGHT`.

```kotlin
LvglFocusNavigation(this).handleKeyEvent(KeyEvent.KEYCODE_DPAD_RIGHT)
```

### `LvglScreenReader`

Object that announces LVGL focus changes: `initialize(context)` and
`announce(activity, text)`.

```kotlin
LvglScreenReader.announce(this, "Widget showcase")
```

### Accessibility coverage note

The public classes above (`LvglAccessibilityManager`, `LvglScreenReader`,
`LvglAccessibilityDelegate`, `LvglFocusNavigation`) provide announcements,
state and focus navigation. TalkBack virtual nodes for `LvglUi` app screens are
provided internally by `LvglSurfaceView.getAccessibilityNodeProvider()`; they
are documented, but not a public ABI, in [accessibility.md](accessibility.md).

## perf

### `LvglPerformanceMonitor`

Object that tracks FPS and frame times: `start()`, `stop()`,
`onFrameRendered()`, `getFps()`, `getFrameCount()`, `getStats()` and
`resetStats()`. The engine drives the sink: its native frame bridge calls
`onFrameRendered()` on the render thread once per rendered frame, before the
app's `setFrameCallback()` listener, so an app only calls `start()` and
`stop()`. Do not call the sink from a second loop — a UI-thread timer counts
ticks, not frames. All methods must be called from one thread (the render
thread). It is a debugging aid, not a production profiler. See
[performance.md](performance.md) for the measurement command and caveats.

```kotlin
LvglPerformanceMonitor.start()
LvglPerformanceMonitor.onFrameRendered()
val stats = LvglPerformanceMonitor.getStats()
```
