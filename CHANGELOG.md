# Changelog

All notable changes to the LVGL Android Framework are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [1.5.1] - 2027-01-01

Performance release for animated assemblies. Two rendering fixes make the same
0.86 s roll run at 57-65 fps median on the Z2465N instead of 11-12 fps, with one
surface present per rendered frame and a baked snapshot cache for animated
groups. VersionCode 13.

### Fixed

- **The surface is presented once per rendered frame.** In DIRECT mode LVGL
  calls the flush callback once per invalidated area, and `display_flush_cb()`
  ignored the area and locked, copied the whole framebuffer and posted the
  surface on every call. Ten or forty moving groups invalidate dozens of areas
  per frame, so the render loop stalled on the buffer queue. Non-final flushes
  now only acknowledge the flush and the present happens on the last flush of
  the refresh (`lv_display_flush_is_last`). [BC-056]
- **Animated groups render from a baked snapshot image.** The outermost
  animatable group in a canvas is snapshotted once into an ARGB8888 draw buffer
  and drawn by an `lv_image` sibling using the image widget's rotation/scale/
  pivot API instead of re-layering the live tree every frame. Nested groups
  whose visibility is animated re-snapshot their root once per change; a
  transform or opacity track on a nested group falls back that root to the live
  layer path. The public timeline API is unchanged. [BC-055]

### Added

- Native regression tests for baked groups: snapshot pixels update when a
  nested face flips visibility, root transforms move the image, and a nested
  transform track unbakes the root to the live path.

### Changed

- Measured on the Z2465N (1080x2392 @ 480 dpi, Android 16, release APK, 20 s of
  repeated rolls): Roll 1 **112 fps** median, Roll 10 **65 fps** (was 11), Roll
  40 **57 fps** (was 12), 0 stalls, max frame 37-38 ms. Details and logs in
  `docs/performance.md` and `screenshots/hardware/v151/`.

## [1.5.0] - 2026-12-31

Animated assemblies: app screens can now put a body, pips and a face inside one
transformable canvas group and hand the whole motion to a native timeline on the
LVGL render thread, with one completion or cancellation event instead of a
per-frame Kotlin callback. Full-height roots and growing spacers let a screen use
the whole content area. The Play compliance rules are now shared through
`build-logic` and run as a `playCompliance` task in consumer apps, the bundled
font coverage is guarded, and an announcement with accessibility off no longer
crashes on API 35+. VersionCode 12.

### Added

- **Transformable canvas groups and native timelines.** `CanvasScope.group(...)`
  creates a transformable LVGL group with group-local coordinates and pivot;
  `LvglTimeline`/`LvglTrack` describe translation, rotation, scale, opacity and
  discrete visibility; `LvglUi.playAnimation()` sends the timeline once and the
  toolkit ticks it on the LVGL render thread, emitting
  `LvglUiEvent.AnimationEnd` after the final frame and
  `LvglUiEvent.AnimationCancelled` when a timeline is replaced or cancelled. No
  Kotlin callback runs per frame. A timeline runs only on the built screen, a
  new timeline replaces the previous one, `SCALE` tracks multiply the built
  scale, and a reduced-motion device (`animator_scale == 0`) lands on the final
  frame immediately and emits one `AnimationEnd`. [BC-049]
- **Full-height DSL layouts.** `column(..., fill = true)` and
  `row(..., fill = true)` grow to fill their flex parent, and
  `spacer(grow = true)` absorbs free space along the parent's main axis. A
  filled root gets `min_height: 100%` so a dense screen still scrolls instead of
  clipping its range. [BC-050]
- **Timeline Demo screen** (app screen 1005) in the sample app: 40 dice groups
  in a 3 x 14 canvas, Roll 1 / 10 / 40 and Cancel buttons, completion and
  cancellation counters, and a screen-reader announcement on landing. It is also
  the measured screen for v1.5.0 in `docs/performance.md`.
- **Play compliance for consumer apps.** The `com.lvgl.android.app` plugin now
  exposes a `playCompliance { ... }` extension and a `playCompliance` task; the
  detector lives in `build-logic` (`com.lvgl.android.build.play.PlayRules`) and
  is the single implementation used by the sample app, the template and consumer
  apps. [BC-051]
- **Font coverage guard.** `FontCoverageGuardTest` fails the build on any
  character in `strings.xml` outside the bundled Montserrat subsets (ASCII, the
  degree sign and the bullet), so a missing glyph cannot ship as a tofu box.
  [BC-052]
- **Announcement fallback.** `LvglScreenReader.announce()` drops the event when
  accessibility is off instead of throwing `IllegalStateException("Accessibility
  off")` on API 35+; `LvglScreenReaderTest` covers both states. [BC-053]
- Native timeline, group and fill/grow tests in `native-tests` (including
  cancel/replace/reset, reduced motion, nested group geometry and the layout
  matrix), `LvglTimelineTest` wire-format tests, and the timeline demo row in
  the release smoke walk.

### Fixed

- **`fillWidth` buttons in a row.** A `fillWidth = true` button always received
  `width: 100%`; inside a flex row the first button consumed the line and its
  siblings disappeared. Row buttons now use `flex_grow(1)`; column buttons keep
  full width.
- **`LvglUI.cancelAnimations(screenId)` cancels only that screen.** The native
  cancellation path now receives the screen id instead of cancelling every
  timeline in the engine.
- **A duplicate animatable group id is logged** instead of silently moving the
  wrong node; the timeline base values are keyed to the built screen's nodes.
- **The timeline timer writes only changed group properties.** A style setter
  invalidates the old and new draw area even for an unchanged value, and the
  timer runs every 10 ms; faces that only toggle visibility no longer invalidate
  every tick. Raising LVGL's invalidation buffer was measured slower and is not
  done. [BC-054]

### Changed

- **Play rules moved to `build-logic`.** `PlayRules`, `PlayModule` and
  `PlayViolation` moved out of the guard tests so the sample app, the template
  and consumer apps share one implementation; the library's unit tests depend on
  the included build through composite substitution.
- Docs: `docs/play-store.md` documents the consumer `playCompliance` task,
  `docs/public-api.md` documents the timeline semantics and typography, and the
  agent breadcrumbs record the group/timeline/fill/Play/font/announce decisions
  (BC-049 to BC-053).

## [1.4.3] - 2026-12-30

The release that finishes what 1.4.2 left open: the shipped template is now
Play-ready and held to the same gate as the sample app, a consumer app can reuse
that gate with its own permission set, `java.time` works on API 24-25, and the
high-refresh path that could not be verified in 1.4.2 is now observable on a
120 Hz-capable panel - including the finding that the ROM, not the app, keeps the
panel at 60 Hz. VersionCode 11.

### Changed

- **The Play gate is per module.** `GuardRules.detectPlayComplianceViolations()`
  takes a `PlayModule(prefix, allowedPermissions, requireLauncherQueries,
  launcherActivity, requiredActivityFile, requiredFiles)` instead of hardcoding
  the sample app's paths and `CAMERA`. `PlayComplianceGuardTest` covers the
  sample, `TemplatePlayComplianceGuardTest` covers `template/` with no
  permissions. [BC-043]
- **`tools/verify.ps1` builds the template as a release** (`-p template
  :app:assembleRelease`). That is the only proof that the library's consumer
  ProGuard rules keep the JNI bridge in a new app and that the template's
  signing/minify setup works.
- **`LvglGameActivity` asks for the rate twice.** The window's
  `preferredDisplayModeId` is joined by a `Surface.setFrameRate` vote on the
  rendering layer, re-issued on `onResume()` and after a surface recreation, with
  both requests logged. [BC-044]

### Added

- **The template is Play-ready**: backup and data-extraction rules, a
  `locales_config.xml` referenced by `android:localeConfig`, an in-app licences
  screen reachable from the home screen, `PRIVACY.md` (to host), R8 + resource
  shrinking with a `proguard-rules.pro`, and the same optional release-signing
  configuration as the sample app.
- **Core-library desugaring in the template**, so `java.time` and the other
  desugared APIs work on API 24-25 instead of crashing below API 26.
- **`LvglSurfaceView.setPreferredFrameRate(hz)`** (API 30+) and a
  `LvglActivity.lvglSurfaceView` accessor, so a host that renders continuously
  can vote for its rate without a game activity.
- **Refresh-rate diagnostics.** `LvglGame` logs the display-mode request and
  `LvglSurfaceView` logs the surface vote, because a ROM can accept a request and
  drop it: without the lines, "never asked" and "asked and refused" look the
  same.

### Fixed

- **A cold start could show the home screen instead of the app's screen.**
  `LvglActivity` sets its screen in `onCreateLvgl()`, which runs before the first
  surface creates the display and therefore before `nativeCreate()` has returned a
  handle. The Kotlin engine dropped those requests, so whether the app showed its
  own screen depended on whether the surface happened to exist first. The screen,
  the status text and the battery level are now cached and applied by
  `initialize()`; the walk (which force-stops between screens) exercises every
  launch as a cold start. [BC-046]
- **A cold start could revert to the previous screen when the surface resized.**
  Hiding the status bar after launch grows the SurfaceView (2216 -> 2392 px),
  which takes the display-rebuild path: it stops the render thread, clears the
  task queue and rebuilds. That rebuild fell back to the previously built screen
  because the pending request had already been consumed, so 4 of 6 cold starts
  showed the dashboard instead of the requested screen. The pending request now
  survives until a build satisfies it; 20 of 20 cold starts across five screens
  were correct on the 1080x2392 device. [BC-048]
- **Two app screens shared one screen id.** The drawing screen and the licences
  screen were both 1001, so `LvglUi.registerScreen()` replaced one tree with the
  other and a back navigation unregistered the other screen; the Hybrid
  activity's second screen used 1003, the id the drawing screen is reached with.
  The ids are now AppDemo 1000, Licenses 1001, Hybrid 1002/1006, Drawing 1003 and
  Full bleed 1004, and `AppScreenIdGuardTest` fails on any future duplicate.
  [BC-047]
- **Dynamic on-colours followed the baseline violet, not the wallpaper.** A
  checked switch drew a dark-violet thumb on the brown/orange track of the
  dynamic palette, and an unchecked switch looked selected because the raw
  system accent was used as `surfaceVariant`. The on-colours are now derived
  from the actual accent (WCAG contrast, near-black or near-white) and the
  surface variant is a 12-18% tint of the surface. `MaterialPaletteTest` pins a
  >= 4.5:1 ratio for six accents. [BC-045]
- **The refresh vote was attached to the wrong object.** `SurfaceHolder` has no
  `setFrameRate` (it is `Surface.setFrameRate`), and a vote placed only in
  `surfaceChanged()` is lost when the surface is recreated.

## [1.4.2] - 2026-12-30

A release-engineering and evidence release. No new API. It makes the release
repeatable (one command, one version source, a dry run before tagging), makes the
published artifact prove the features it ships, and records measured performance
from a physical device, with the second device's rows carried over and labelled.
The one pacing question that could not be verified is stated where it matters:
the high-refresh observer has not been observed on a 90/120 Hz panel. VersionCode
10.

### Fixed

- **Two layout defects the size matrix reproduced.** The dashboard's peripheral
  chips were 480 px wide inside a 438 px row in the 1280x800 landscape layout (a
  plain lv_obj defaults to a percentage width, which resolved against the panel
  rather than the row); they are now content-sized. The sidebar's blank tail
  turned out to be the deliberate FAB clearance, so the assertion now encodes
  that contract instead of the assumption.
- **16 KB page alignment.** Native libraries now link with
  -Wl,-z,max-page-size=16384. Play requires it from November 2025 and lint
  reported Aligned16KB; verified as `LOAD ... 0x4000`.
- **Accessibility click reporting.** Both surface views call performClick() on
  ACTION_UP, so TalkBack and click listeners see taps that LVGL handles.
- **The performance monitor counted the screen build.** The first frame after
  start() is now a warm-up that only seeds the clock, so a measured average or
  maximum no longer includes a multi-second startup spike.
- **The render thread did not follow a refresh-rate change.** A display-mode
  switch does not recreate the activity, so the frame interval stayed at the old
  value; LvglMotionConfig now listens to the default display and re-polls when
  the rate changes.
- **HybridSampleActivity had no entry point.** It was in the resolver but no
  screen or dashboard row started it, so the hybrid sample was reachable only
  through the test harness. It now has a dashboard row.

### Added

- tools/verify.ps1: one command for every release gate (plugin tests, unit and
  guard tests, apiCheck, native tests, native tests under ASan, debug APKs,
  release APKs + AAB, size report, lint, release smoke) with a pass/fail table
  and per-gate logs.
- tools/native-asan.sh and an MSVC branch in native-tests/CMakeLists.txt, so
  AddressSanitizer runs locally (WSL on Windows) instead of only in CI. The
  CMake configure now fails with the reason when the runtime is missing.
- Native **layout matrix** test: the dashboard, widget and layout showcases and
  two app screens at 640x960@240, 1080x2392@480, 1440x3200@560 and
  1280x800@240 landscape, asserting zero lint issues and no blank tail past the
  FAB clearance.
- Guards for the sample registry (SampleRegistryGuardTest: every resolver id is
  on the dashboard or started by another screen, every resolved activity exists
  and is internal), the UI registry contract (LvglUiRegistryTest) and the
  monitor contract (LvglPerformanceMonitorTest, Robolectric).
- Render-loop pacing diagnostics on LVGLPort
  (`pacing: frames=... missed_deadlines=... interval=...ms`).
- docs/size.md, generated by tools/size-report.ps1 -Format markdown; README and
  AGENTS.md link it instead of retyping sizes.
- Release **dry run**: the Release workflow can be dispatched with
  publish=false to run build, sign, size, lint, smoke, checksums and notes
  without publishing.
- template/.gitignore (T-16), so a copied template does not commit app/build,
  .gradle or local.properties.

### Changed

- **The release smoke walks every app screen** (1000-1004) instead of only the
  showcase, and asserts that the drawing hand *moves* between two captures. That
  is the gate that catches an R8-dead frame callback in the shipped artifact.
- bump-version.ps1 rewrites every copy of the version (generator constant, both
  template files, doc banners) in one pass, and
  LvglAppGeneratorTest.frameworkVersionMatchesEveryCopy asserts them.
- Lint clean-up: redundant API-24 checks removed, StaticFieldLeak and InlinedApi
  suppressed with reasons, the sample no longer requires a touchscreen and
  repeats the app label, and two unused strings were deleted.
- Both `LvglSurfaceView` classes expose `performClick()` (an override of the
  platform method) so a tap reaches TalkBack and `setOnClickListener()`; the API
  dump records the two entries.
- The performance page documents the warm-up frame, the pacing diagnostics and
  the canvas-text repaint cost; motion.md documents the refresh-rate observer;
  interop.md and public-api.md document screen-registry ownership.

### Size

Measured from this release's artifacts (tools/size-report.ps1): the numbers are
in [docs/size.md](docs/size.md). Within the 4 MB per-ABI and 6 MB universal/AAB
budget.

## [1.4.1] - 2026-12-29

The first release after the drawing work: fixes for two release-only defects the
1.4.0 build only exposed under AddressSanitizer and a release link, plus the
measured performance table and a documentation truth pass. No new features, no
removals. VersionCode 9.

### Fixed

- **AddressSanitizer: stack-use-after-scope in the app-screen JSON parser.**
  `JsonParser` stored a `const std::string&`, and `ui_update_node()` passed a
  `const char*`; the compiler materialised a temporary `std::string` that died
  at the end of the constructor call, so every `LvglUi.updateNode()` read stale
  stack. The class now owns a copy when handed a C string and deletes the
  rvalue overload so a temporary can never be bound again.
- **Release link: undefined symbol `lvgl_android::dispatch_frame(float)`.**
  The forward declaration is inside `namespace lvgl_android` but the definition
  sat at global scope, so only the release link failed. The definition now lives
  in the namespace next to `ui_emit_event()`.
- **The performance monitor was not fed unless an app installed a frame
  callback.** `LvglEngine` now registers its native frame bridge unconditionally
  when the native handle is created, so `LvglPerformanceMonitor` is ticked from
  the render thread once per rendered frame for every app.
- **The game sample fed the monitor from a UI-thread `Handler` loop.** That
  counted `postDelayed` ticks instead of rendered frames (and would have
  double-counted alongside a frame callback). The loop stays for the game
  simulation; the sink is left to the engine. `wired-performance-caller` now
  checks the engine bridge and rejects a registration behind a conditional.
- **`LvglPerformanceMonitor.start()`/`stop()`/`resetStats()` raced the render
  thread.** The published state is volatile and `running` is written last on
  start and first on stop, so a start from the UI thread cannot race the first
  frame.

### Changed

- `screenshots/` and the README gallery now show the drawing and full-bleed
  samples; the two screenshots that predated 1.4.0 were re-captured.
- `tools/ci-dynamic.sh` treats `INSTRUMENTATION_ABORTED`, `System has crashed`,
  `Starting 0 tests` and `ShellCommandUnresponsiveException` as an unhealthy
  emulator, strengthens its device-readiness probe (boot animation stopped,
  packages scanned, two responsive shell round trips) and recovers with a
  bounded `adb reboot` plus a settle window instead of waiting for a wedged
  system server. A failure on a healthy device is still never retried.
- Documentation: the performance page no longer claims there is no native frame
  callback, the quickstart covers drawing/frame callback/full bleed, and
  `AGENTS.md` records the two release traps above.

### Added

- A second full-bleed sample screen (`FullBleedSampleActivity`, screen id 1004)
  with no canvas, so the chrome-less path is proven independently of drawing.
- `docs/performance.md` records measured results from a physical device run,
  with the device, refresh rate, motion scales and the raw log location.
- `screenshots/hardware/v141/` holds the two-device capture set and its verdict
  document (`QA.md`), plus the raw performance logs.

### Size

Measured from this release's artifacts (`tools/size-report.ps1`, budget in
brackets): **1.39 MB** arm64-v8a (4 MB), **1.41 MB** x86_64 (4 MB), **2.17 MB**
universal APK (6 MB) and **4.36 MB** AAB. Within budget.

## [1.4.0] - 2026-12-29

Drawing primitives for app-defined screens, a render-thread frame callback, and
full-bleed screens — the capabilities a real app (a watch face) needed. No
removals; `updateNode` gained parameters, which is binary-incompatible for
already-compiled callers (the library is not on Maven yet). VersionCode 8.

### Added

- Drawing shapes for app-defined screens. `LvglUiScope.canvas(w, h) { ... }`
  gives absolute dp coordinates, and `CanvasScope` fills it with `circle`,
  `rect`, `line`, `arc`, `polygon` and `text`. Every shape carries
  `rotationDeg`, a `pivotX`/`pivotY` in canvas dp and a `scale`, so a hand,
  needle or pointer can be rotated without rebuilding the screen:
  `LvglUi.updateNode(screenId, nodeId, rotationDeg = ...)`.
- `LvglPaint` (`Solid`, `Linear`, `Radial`, `Conical`) for shape fills.
  Polygons and arcs are rasterised in-process by a scanline rasteriser with
  4x4 supersampling behind an `lv_canvas`, rather than by LVGL's vector engine
  (ThorVG is ~840 KB of source and would be compiled into every app). See
  [BC-039](docs/agent-breadcrumbs.json).
- `LvglUi.updateNode` accepts `rotationDeg`, `pivotX`, `pivotY`, `scale` and a
  text `color`, so a clock's weekend day can be recoloured at runtime.
- Full-bleed app screens: `LvglUi.registerScreen(..., fullBleed = true)` drops
  the status bar and app bar and centres the content, for a watch face, a game
  board or a viewfinder.
- `LvglUi.screenJson(id)` returns a registered screen's JSON wire format, so an
  app can feed its own screen to the host-side renderer.
- `LvglEngine.setFrameCallback(LvglFrameCallback)` and the `LvglFrameCallback`
  fun interface: one callback per rendered frame on the render thread, with the
  real frame delta in milliseconds. This is the frame-accurate tick a sweeping
  hand or a gauge needle needs, and it replaces the "expected native bridge
  shape" that `LvglPerformanceMonitor` documented but which did not exist. The
  engine's bridge now also drives `LvglPerformanceMonitor.onFrameRendered()`.
- A tappable canvas: `canvas(onClick = ...)` opts a drawing into a tap.
- Host-side offscreen renderer: `native-tests` now also builds `lvgl_render`,
  which renders a built-in screen or an app-screen JSON tree to a PNG. It is
  the design loop for screens that are slow to iterate on a device, and it
  consumes the same wire format the Kotlin DSL produces.
- Native regression tests covering every drawing shape, the per-screen drawing
  resource pool, and a polygon gradient resolved in shape space.
- `JniMethodNameGuardTest`: fails when a `GetMethodID` name is not covered by
  both an interface keep rule and an implements rule, with a canary proving that
  keeping the interface alone is not enough.

### Changed

- `LvglUi.updateNode` gained `rotationDeg`, `pivotX`, `pivotY`, `scale` and
  `color`. The existing parameters keep their defaults, so Kotlin callers are
  source-compatible, but the JVM signature changed: this is a
  binary-incompatible change for already-compiled callers. The library is not
  published to Maven yet, so nothing is affected in practice.
- `LvglUi.updateNode`'s JSON patch is built by an internal `updateNodeJson` so
  the wire keys are covered by a unit test.
- The consumer ProGuard rules now keep every JNI-listened interface **and** its
  implementation, because R8 renames a lambda's implementation method when
  nothing in Java calls it — which is exactly the case for a callback only
  native calls. Without it a release build silently lost the frame callback.

### Fixed

- A polygon's fill gradient was resolved in canvas dp while the rasteriser
  samples in buffer pixels, so a shape far from its own origin clamped to one
  end of the gradient.

### Size

Measured with `tools/size-report.ps1` on the release artifacts: see the table
in the release notes. The drawing support spends none of the 4 MB per-ABI
budget.

## [1.3.3] - 2026-12-29

LVGL updated to v9.6.1 and hardened from a two-device QA pass (a 1080x2392@480dpi
phone and a 640x960@240dpi phone). No public API removals; the navigator gained a
default no-op method. VersionCode 7.

### Changed

- LVGL updated from v9.6.0 to v9.6.1 (Git submodule + every document that
  states the shipped version). v9.6.1 is a patch release: dropdown options,
  `lv_label_get_letter_on()` recolor hang, bar draw-task events, input-device
  deletion and software-draw overflow fixes, with no public API change.
- `lv_conf.h` now defines `LV_COLOR_FORMAT_DEFAULT` (`XRGB8888`) instead of the
  deprecated `LV_COLOR_DEPTH`. Byte-identical to the old depth-32 layout, so
  the flush callback's R/B swap is unchanged.

### Added

- Docs-consistency guard for the LVGL version: `DocsConsistencyTest` reads
  `lv_version.h` and fails when `README.md`, `AGENTS.md`,
  `THIRD_PARTY_NOTICES.md` or the in-app licence disclosure still state the
  previous release.
- Native regression test for the 9.6.1 dropdown fix: replacing a dropdown's
  options while its popup is open must re-point the list label at the new
  string (a use-after-free in 9.6.0).
- `LvglEngine.ScreenNavigator.captureStill()` (default no-op) and
  `LvglActivity.onCaptureStill()`, so the built-in camera screen's Capture
  button can drive a real Camera2 still.

### Fixed

- Device QA on a 1080x2392@480dpi phone and a 640x960@240dpi phone found:
  - The device-map chips clipped their value line. The line budget ignored the
    chip's top/bottom padding, and the diagram was too short for two lines at
    the smallest font. The budget now reserves a gap on each side and the
    diagram grows until the shortest chip fits.
  - The camera sample's native preview overlay covered the LVGL "Camera2
    Preview" heading and status on the small phone, and its capture button was
    off-screen. The LVGL camera screen now reserves the preview band and pushes
    its text below it, and Capture is an LVGL button in the flow.
  - The app-demo slider and progress bar were clipped by their card:
    `ui_make_slider`/`ui_make_progress` grow to fill a row, which grows the
    height in a column card. The app-screen builder clears the grow.
  - The switch rendered about twice its intended size on the low-density phone:
    LVGL sizes it from `LV_DPI_DEF`, not the real density. It is now sized from
    the actual DPI.
  - `LvglGameActivity` used the deprecated `WindowManager.getDefaultDisplay()`.
- `nativeCaptureFrame()` read `fb1` from the UI thread while the render thread
  was writing it, so a captured frame could tear. It now snapshots the buffer
  the flush callback last rendered into, on the LVGL thread.
- `captureFrame()` and `dumpLayoutReport()` now dispatch to the render thread
  through one bounded helper. A caller already on the render thread (a node
  callback) runs inline instead of waiting on itself for the whole timeout, and
  a timed-out dispatch no longer reads a result a late task can still write.
- Clearing the render task queue raced `scheduleTask()` from other threads; it
  now runs under the engine mutex, and `shutdown_display()` is never called
  while that mutex is held.
- `LvglEngine.shutdown()` clears its handle before the native teardown, so a
  caller that reads it afterwards bails out instead of using a freed engine.
- Two compiler warnings: an unused `kInsideCount` constant and an unused lambda
  capture in `nativeUpdateNode()`.

## [1.3.2] - 2026-12-10

Completes the December audit backlog that v1.3.1 was tagged before. No public
API changes. VersionCode 6.

### Added

- Host-side native test harness (`native-tests/`) with a tracking allocator,
  dialog and showcase window/rebuild stress tests and a display-rebuild
  regression; CI runs it under AddressSanitizer.
- Robolectric suites for `DpiManager` and the accessibility node provider.
- Docs-consistency guard (governance docs and changelog against
  `gradle.properties`) and a shared `TestRepo` locator for guard tests.

### Changed

- `ROADMAP.md` is now a forward-looking plan (ADR-021); completed phases are
  summarised and every ADR is preserved.
- Documentation reconciled with the code across 21 files (versions, sizes,
  module paths, camera/privacy behaviour, motion and performance caveats,
  third-party notices, breadcrumb symbols).
- The dynamic harness accepts any connected device, not only `emulator-N`, and
  falls back to `ApplicationExitInfo` when a device hides its logcat buffers.
- The screenshot gallery is refreshed from a physical Android 16 device.
- `DpiManager` size classes use `smallestScreenWidthDp`, so a split-screen
  window is not reclassified as a phone.

### Fixed

- `LvglPerformanceMonitor.start()` did not reset its measurement window.
- `isCharging()` was false for a full, plugged-in battery.
- Package updates fired a spurious removal callback.
- `captureFrame()`'s JNI declaration was non-null while native returns null.
- The SoC name could be empty.
- `DisplayMetricsManager` used the application context.
- Removing an unknown accessibility listener could unregister the system one.
- The JSON form feed was an invisible literal in the source.
- The layout-report JSON writer could write one byte past its buffer.
- `lv_display_set_dpi()` was called from the UI thread.
- Tapping the dialog body dismissed the dialog.
- The motion-path walk scanned the whole tree every frame, and negative
  animation ranges were biased by one.
- Border widths were raw pixels instead of dp.
- An unregistered app screen was recorded as the current screen.
- Dead engine fields and unused spring factories were removed, section
  captions measured a pre-layout parent, and `Engine::reset(keep)` orphaned
  springs.
- Stale `lv_conf.h` defines; the assert handler was never wired.
- The `setContentView` guard scanned only app sources and flagged plain
  activities; the crash-pattern guard missed bare `FATAL`/`ANR`.
- `GestureLogicTest` used JVM `assert`, `DpiManagerTest` asserted nothing,
  `LvglUiTest` leaked registry state, and explicit node ids could collide with
  auto-assigned ids.

### Notes

- v1.3.1 was published before this work was finished; v1.3.2 is the complete
  release.

## [1.3.1] - 2026-12-09

Correctness, threading and release-integrity fixes. No public API changes.
VersionCode 5.

### Added

- Host-side native test harness (`native-tests/`): builds real LVGL with the
  production `lv_conf.h` and the production UI sources, stubs only the Android
  layer, supports AddressSanitizer and runs in CI. It already caught a real
  status-bar crash. [BC-014]
- `lvglApp.overwrite` for the `com.lvgl.android.app` plugin; `createLvglApp`
  refuses to overwrite existing files by default, and package names are
  validated as dot-separated Java identifiers.

### Changed

- `LvglEngine.initialize()`, `shutdown()` and app-screen registration are
  synchronized; the native handle and cached device info are volatile; the
  launcher listener, device info and registered screens are replayed after
  initialization, so a screen registered before the engine exists is no longer
  lost. `LvglUi`'s registry is thread-safe.
- Motion opt-out no longer pushes fallback values and unregisters the settings
  observer; the refresh rate is read through `DisplayManager` so an
  application context is enough.
- The release workflow verifies the signing certificate, derives release notes
  from the tag and fails on a tag/version mismatch, and runs the size budget and
  `lintVitalRelease`; CI builds the AAB as a separate step.
- The template and the scaffolding plugin read the framework version from one
  constant that a unit test keeps in step with `gradle.properties`.

### Fixed

- Snackbar action left its auto-dismiss timer alive, which then deleted the
  freed object (use-after-free).
- The status bar crashed when device info had not been pushed, as in a plain
  `LvglSurfaceView` interop host.
- `ui_make_grid` resized the grid itself instead of each newly created child.
- A secondary finger's lift could be forwarded as a release of LVGL's primary
  touch point, latching the input device.
- Camera still capture could crash on a closed reader, and a capture pending
  on a released session could hang forever; preview session start failures are
  now handled.
- A second engine after `shutdown()` skipped `lv_init()`; the render thread now
  detaches from the JVM on exit.
- `ConfigurationManager` compared against the live framework `Configuration`.
- Accessibility actions reported success unconditionally, accessibility focus
  was not tracked, and node queries crossed JNI.
- The IME sample leaked its `LvglSurfaceView`; the App Demo and Licenses
  screens were never unregistered and started an activity from the LVGL thread.
- Documentation: supported-version tables, release checklist, measured
  APK/AAB sizes, module tree, in-app LVGL licence notice and camera-privacy
  wording.

## [1.3.0] - 2026-11-26

ROM-faithful motion and sensor-accurate camera aspect. VersionCode 4.

### Added

- `LvglMotionConfig` (`com.lvgl.android.motion`): polls the device's animation
  scales (`Settings.Global`), framework animation durations and
  `ViewConfiguration` fling/touch constants once at startup, logs the polled
  values, and pushes them to LVGL through `LvglEngine.applyMotionConfig()`.
  Apps can supply a snapshot with `setOverride(config)` or turn default polling
  off with `setEnabled(false)`. See [docs/motion.md](docs/motion.md).
- Camera aspect API: `LvglCameraPreview.displayAspect` exposes the effective
  on-screen aspect derived from the sensor active array, and
  `setDisplayAspectListener { aspect, width, height -> ... }` notifies apps when
  rotation, zoom or camera switching changes it. The camera sample subscribes
  and re-fits its native preview overlay from the published aspect.
- `V130GuardTest` with five fail-closed wiring detectors and canaries:
  `wired-motion-config`, `wired-native-motion-setter`, `wired-scroll-throw`,
  `camera-aspect-active-array` and `wired-camera-aspect-listener`. A feature
  that exists in source but is never called now fails the guard suite.
  [BC-014, BC-037]

### Changed

- `LvglActivity` installs `LvglMotionConfig` by default on create and on
  configuration change; `LvglEngine` declares and calls the native
  `nativeSetMotionConfig` JNI setter, and native code applies the fling scale
  with `lv_indev_set_scroll_throw()` and uses the polled durations for spring
  and window transitions.
- Camera preview sizing no longer infers aspect from `getOutputSizes()` alone:
  the static active-array size and a `CaptureResult` crop-region callback keep
  the overlay aligned with what the sensor actually captures.
- [docs/performance.md](docs/performance.md) documents the measurement command
  and states plainly that measured numbers will be recorded only after a
  hardware run; no emulator or invented values are presented as results.

### Fixed

- Camera overlays no longer drift out of alignment after rotation, zoom or
  camera switching, because aspect is republished by the capture callback
  instead of being sampled once from output sizes.
- Motion values are read from ROM settings and framework durations instead of
  being hard-coded in the UI kit, with bounded single-shot reads and fallbacks
  so a missing setting can never block startup.

## [1.2.0] - 2026-11-25

General Android adoption release: the framework is now positioned and
documented for use inside an ordinary Android app, with interop, accessibility
and escape hatches treated as first-class features. VersionCode 3.

### Added

- `HybridSampleActivity` (`com.lvgl.sample`, not exported): a plain
  `AppCompatActivity`-style host that mixes `LvglSurfaceView` with native
  Android views and proves both directions of the bridge — native buttons
  switch LVGL screens and push text via `LvglUi.updateNode()`, and LVGL node
  events reach a native `TextView` through `LvglUi.listener` on the UI thread.
- Accessibility node-provider bridge: `LvglSurfaceView.getAccessibilityNodeProvider()`
  returns an internal provider that mirrors `LvglUi` app screens (ids ≥ 1000)
  as virtual TalkBack nodes, with clickable/checkable/range state, focus and
  progress actions, and events pushed back through `LvglUi.updateNode()`.
  The exact scope and native-view fallback are documented in
  [docs/accessibility.md](docs/accessibility.md).
- `IntegrationGuardTest` with seven fail-closed wiring detectors and canaries:
  `wired-multiwindow-pip`, `wired-gesture-results`, `wired-performance-caller`,
  `wired-launcher-receiver`, `wired-accessibility-announcements`,
  `wired-camera-permission` and `wired-ui-event-bridge`. A feature existing in
  source is no longer treated as evidence that it is actually wired. [BC-037]
- Governance and adoption docs: `docs/interop.md`, `docs/accessibility.md`,
  `docs/performance.md`, `docs/migration.md`, `SECURITY.md` and `SUPPORT.md`;
  CONTRIBUTING, README, quickstart, public API, Play and release-checklist
  documentation updated.
- Camera interop: `LvglCameraPreview.allCameraIds()` enumerates logical and
  physical sensors, and the sample cycles them on tap.

### Changed

- The framework is documented as a **general Android UI framework** with an
  honest trade-off table and pointers to interop and migration. It is no longer
  positioned as embedded-only or as a wholesale replacement for Compose/XML.
- `LvglCameraPreview.selectPreviewSize(cameraId, target)` and the
  `chosenPreviewSize` property choose the available YUV_420_888 size with the
  closest aspect ratio; the native preview overlay is letterboxed/centred to
  that aspect instead of being stretched into a fixed box.
- Supported-version matrix, security reporting and PR/CI expectations are
  documented in `SECURITY.md`, `SUPPORT.md` and `CONTRIBUTING.md`.
- Play Console forms, the store listing and the privacy-policy URL are stated
  explicitly as manual user steps; CI gates cover the project-side artifacts
  only.

### Fixed

- The camera sample's preview no longer stretches or crops: its surface is
  fitted to the camera sensor's aspect ratio, recomputed on camera switch and
  configuration change.
- Features that were implemented but not called are now caught: integration
  guards verify call paths (gesture results, performance sink, launcher
  receiver, accessibility announcements, camera permission and UI event bridge)
  and fail closed on missing sources. [BC-037]

## [1.1.0] - 2026-11-24

Release-artifact integrity: fail-closed gates, a smoke test of the shipped APK,
and an AAB that bundles without ABI splits.

### Added

- Release-artifact verification: CI runs a release APK smoke test and
  `lintVitalRelease`, and the release workflow blocks on the smoke. The dynamic
  harness can run against the release APK, so R8/JNI survival is verified through
  runtime native init. [BC-037]
- Gate integrity canaries, including wiring canaries that prove each detector is
  actually invoked by its guard test rather than merely defined. [BC-014, BC-037]
- `MainActivity` accepts a `SMOKE_SCREEN` intent extra so the dynamic harness can
  reach the eight non-exported sample activities through the one exported entry
  point. [BC-035]
- Animated showcase windows have a visible close button.
- The audio showcase window gains a 12-band equalizer.
- The camera sample's copy is explicit that frames are processed locally and no
  camera imagery is shown on screen.

### Changed

- Toolchain aligned with the target API: AGP is upgraded from 8.2.0 to 8.10.1 and
  the Gradle wrapper from 8.5 to 8.11.1, so compileSdk/targetSdk 36 is officially
  supported and a Gradle check blocks an AGP/SDK mismatch instead of warning
  about it.
- The AAB is built separately from the APKs: `bundleRelease` fails when ABI
  splits and R8 resource shrinking are both enabled, so the bundle step uses
  `-Plvgl.bundleNoSplits=true`. Per-ABI APKs still come from `assembleRelease`;
  Play receives the AAB.

### Fixed

- CI gates no longer pass when their input is missing or malformed. A malformed
  layout-lint report fails `LayoutLintRules` instead of parsing as zero issues,
  and `size-report.ps1` fails when an expected per-ABI release APK is absent.
  [BC-037]
- `PlayComplianceGuardTest` is now a pure detector with canaries that parses and
  checks attribute values instead of only string presence; `HardRuleGuardTest`
  scans every `.kt` file under `app/src/main/java` instead of only
  `*Activity.kt`. [BC-035, BC-037]
- A `?: return` inside `MachineCommentValidationTest` could turn a parse failure
  into a passing test; the parse result is now asserted explicitly. [BC-037]
- Only `MainActivity` is exported in the shipped manifest. A Craft Anything
  inspection of the release APK found nine activities with `exported=true` and
  no intent filters; the eight sample activities are now `exported=false`, so
  they can no longer be launched externally. [BC-035]
- The CI dynamic job no longer fails on system-process noise. The harness's
  crash check matched the Bluetooth stack's `Start Timeout Delay` log and its
  own SIGABRT on the unaccelerated CI emulator; it now fails only on a crash or
  ANR in the sample app, guarded by `DynamicHarnessGuardTest`. [BC-036]
- The CI dynamic job installs the universal debug APK via the harness instead
  of the removed per-ABI `app-debug.apk` path.
- FAB insets are now accounted for, so the button no longer overlaps nearby
  content.

## [1.0.0] - 2026-11-04

The first public release: an Android framework for building native-looking apps
with LVGL, plus a demo app that showcases every app type.

### Framework

- LVGL v9.6.0 as a Git submodule, a reusable `lvgl-android` library module and a
  sample `app` module.
- Process-wide `LvglEngine` singleton with owner-scoped display rebinding and a
  dedicated vsync-aware render thread.
- `LvglActivity` base class with a `LvglSurfaceView` render surface, touch
  input, immersive mode, insets handling and configuration-change support.
- `LvglEngine.initialize()` reports a missing native library through
  `nativeLoadError` instead of crashing.
- App-defined screens declared in Kotlin with the `LvglUi` DSL and rendered by
  the native UI kit (`registerScreen`, `updateNode`, node callbacks, typed
  events).
- `LvglLauncherActivity` with a native app grid and tap-to-launch through
  `LauncherAppListener`.
- `LvglGameActivity` with a vsync-aware frame loop and refresh-rate selection.
- `LvglInputMethodService` for keyboard apps.
- `LvglCameraPreview` Camera2 helper with runtime-permission support.
- `LvglNavigation` screen back-stack helper.
- `LvglPerformanceMonitor` FPS and frame-time reporting.
- `LvglDeviceInfo` and `LvglSystemControl` for the device-aware dashboard and
  its functional backlight/volume panels.
- Accessibility: `LvglAccessibilityManager`, `LvglFocusNavigation`,
  `LvglScreenReader`, `LvglAccessibilityHelper` and `LvglAccessibilityDelegate`.
- Input: `LvglInputProcessor`, `GestureRecognizer`/`Gestures`,
  `HardwareKeyboardHandler` and `LvglSurfaceViewWithGestures`.
- Display and configuration helpers: `DpiManager`, `DisplayMetricsManager` and
  `ConfigurationManager`.
- Multiwindow, picture-in-picture and foldable support via `MultiWindowManager`.

### Theming

- Material 3 tonal palette (`MaterialPalette`) shared between Kotlin and native.
- `MaterialTheme` with dark/light mode, Material You dynamic colours (API 31+)
  and an app-local dark-mode override.
- `LvglThemeBridge` pushes the palette to native, which rebuilds the screen.
- Native Material 3 component kit: buttons (filled/tonal/outlined/text + danger),
  chips, FAB, cards, text field, divider, bottom nav, dialog, snackbar and a
  top app bar.

### Demos

- M5Tab5-style device dashboard as the home screen: a phone outline filled with
  the components actually detected on the device, floating control panels and a
  shared status bar.
- Widget showcase with the full Material 3 component gallery.
- Spring-physics showcase with animated windows (system gauges, sensors,
  quick controls, audio).
- Launcher sample listing the real installed apps and launching them.
- Game sample with a playable tap-the-target game.
- App Demo: a complete screen declared in Kotlin with the `LvglUi` DSL.
- Camera and layout/interactive samples.

### Developer experience

- `docs/quickstart.md` — a five-minute walkthrough.
- `docs/public-api.md` — a reference of every public class.
- `template/` — a standalone Gradle app project using a composite build.
- `com.lvgl.android.app` Gradle plugin (`build-logic/`) that scaffolds a new LVGL
  app module.
- KDoc on the public API and Dokka HTML output.
- `lvgl-android/consumer-rules.pro` — consumer ProGuard/R8 rules.
- `api/lvgl-android.api` — binary-compatibility dump checked by `apiCheck`.
- `tools/dynamic-test.ps1` — emulator harness that walks every screen and fails
  on crashes or layout-lint warnings.
- `tools/size-report.ps1` — release size budget report.
- `tools/bump-version.ps1` — single-source version bump.

### Google Play readiness

- Target API 36, 64-bit ABIs, AAB output and release signing.
- Runtime permissions; only the optional `CAMERA` permission is requested.
- Backup and device-transfer rules (`backup_rules.xml`,
  `data_extraction_rules.xml`).
- Predictive back, locale config and multi-window support.
- `PRIVACY.md` and `docs/play-store.md`.
- In-app open-source licence disclosure.
- `PlayComplianceGuardTest` machine-checks the Play requirements.

### Build and size

- R8 full mode, resource shrinking, per-ABI splits and the static C++ STL.
- ~1.3 MB per-ABI release APK, ~2.1 MB universal, ~4.13 MB AAB.
- Unit, guard, annotation and instrumented tests, plus GitHub Actions CI.

### Testing

- Unit, guard, annotation and instrumented tests.
- GitHub Actions CI: build, lint, tests, API check, plugin tests, size report and
  an emulator walk.
