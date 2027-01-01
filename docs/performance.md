# Performance measurement and honest caveats

> Applies to v1.5.1. This page explains how to measure LVGL rendering with
> `LvglPerformanceMonitor`, what to expect on real hardware, and where a custom
> render thread has costs. Section 2 records a **measured** run on two physical
> devices; no emulator or estimated figure is presented as a result.

## 1. Measuring with `LvglPerformanceMonitor`

`LvglPerformanceMonitor` is a `object` in `com.lvgl.android.perf`. It logs one
line per second on tag `LvglPerfMon` and exposes the same values programmatically.

```kotlin
import com.lvgl.android.perf.LvglPerformanceMonitor

LvglPerformanceMonitor.start()          // resets counters, starts the window
// The engine feeds onFrameRendered() once per rendered frame, on the render
// thread. No app-side loop is needed.
// ...
val stats = LvglPerformanceMonitor.getStats()
// fps, frameCount, avgFrameTimeMs, minFrameTimeMs, maxFrameTimeMs
LvglPerformanceMonitor.stop()
```

- `getFps()` �?" frames per second over the last completed one-second window.
- `getFrameCount()` �?" frames since `start()`.
- `getStats()` �?" snapshot map with the keys above; frame times are in ms.
- `resetStats()` �?" clears frame-time statistics but keeps the frame count and
  the running flag.

**The engine drives the sink.** `LvglEngine` registers its native frame
bridge unconditionally when the native handle is created, and the bridge calls
`onFrameRendered()` on the render thread before the app's
`setFrameCallback()` listener runs. An app does not have to feed the monitor,
and must not add a second caller: a `postDelayed` loop on the UI thread counts
ticks rather than rendered frames and double-counts if the app also installs a
frame callback. The `wired-performance-caller` integration guard fails the
build if the bridge stops feeding the sink or is registered behind a
conditional. (A host that renders LVGL without creating an engine display �?" a
test harness �?" can still call the sink itself.)

The **first frame after `start()` is a warm-up**: it seeds the frame clock and
is not counted, because `start()` usually runs before the first surface frame
exists and that delta is the screen build (seconds), not a frame time. Without
it, the average and the maximum of a run are inflated by the build.

The hot path takes no lock. `start()`, `stop()` and `resetStats()` are safe to
call from the UI thread: their state is volatile, `start()` publishes `running`
last and `stop()` clears it first, so a UI-thread start cannot race the first
frame. `getStats()`/`getFps()` may be read from any thread. It is a debugging
aid, not a production profiling tool.

### Measurement command

Run on a physical device, with the release APK (not the debug build), at a
fixed refresh rate and brightness, for at least 60 seconds per screen.

Two device-side traps cost more time than the measurement itself:

- **The monitor must be started.** The sample accepts
  `--ez PERF true`, which calls `LvglPerformanceMonitor.start()` in
  `MainActivity` and the measured activities (see `SamplePerf`). An app calls
  `start()` from its own startup path.
- **A device can silence the log buffers.** With `persist.log.tag=S` the
  monitor's line never appears and the run looks empty. Re-enable just its tag
  for the measurement (a per-tag property, nothing persistent changes):
  `adb shell setprop log.tag.LvglPerfMon I`.

```powershell
# 0. Install the artifact being measured (release, never debug), and make the
#    monitor's tag visible if the device silences logs.
& "$env:ANDROID_HOME\platform-tools\adb.exe" install -r app\build\outputs\apk\release\app-universal-release.apk
& "$env:ANDROID_HOME\platform-tools\adb.exe" shell setprop log.tag.LvglPerfMon I

# 1. Record the device configuration and the motion values actually polled.
& "$env:ANDROID_HOME\platform-tools\adb.exe" shell wm size
& "$env:ANDROID_HOME\platform-tools\adb.exe" shell wm density
& "$env:ANDROID_HOME\platform-tools\adb.exe" shell settings get global animator_duration_scale
& "$env:ANDROID_HOME\platform-tools\adb.exe" shell settings get global transition_animation_scale
& "$env:ANDROID_HOME\platform-tools\adb.exe" shell settings get global window_animation_scale
& "$env:ANDROID_HOME\platform-tools\adb.exe" shell dumpsys display | Select-String 'mRefreshRate'
& "$env:ANDROID_HOME\platform-tools\adb.exe" logcat -d -s LvglMotionConfig

# 2. Clear old logs, start the measured screen, exercise it for ~60 s.
& "$env:ANDROID_HOME\platform-tools\adb.exe" shell logcat -c
& "$env:ANDROID_HOME\platform-tools\adb.exe" shell am start -n com.lvgl.sample/.MainActivity --ei SMOKE_SCREEN 1003 --ez PERF true
# ... interact for ~60 s ...

# 3. Dump the monitor. Capture one line per completed one-second window.
& "$env:ANDROID_HOME\platform-tools\adb.exe" shell logcat -d -s LvglPerfMon
```

Keep the monitor's `start()`/`stop()` calls in the app around the measured
window; the engine's native frame bridge drives `onFrameRendered()` from the
render thread, so the numbers are rendered frames, not a UI-thread timer. Capture the logcat line
(`FPS: �?� | Avg: �?�ms | Min: �?�ms | Max: �?�ms | Total: �?� frames`) and `getStats()`
if the app surfaces it. For comparison, also capture the optional layout-lint
tag `LVGLLayout` and the engine tag `LvglEngine`. Repeat per screen and note the
device, Android version, ABI, refresh rate and motion scales alongside each row.

## 2. Results — measured on physical devices

Measured with the **release APK** (`app-universal-release.apk`), 60 s per
screen after a 15 s settle, one `LvglPerfMon` line per completed second.
**FPS** is the median of the completed one-second windows after the first two.
**Frame time** is the cumulative average / minimum / maximum from the last line
of the run: the first frame after `start()` is a warm-up and is excluded, and a
gap of a second or more is reported as a **stall** instead of a frame time, so
a screen build or a cold start cannot inflate the average.

### v1.5.1 - Z2465N (arm64-v8a, Android 16 / API 36, 1080x2392 @ 480 dpi)

The same **Timeline Demo** (1005), the same 20 s repeated-roll exercise and a
release APK, after the two 1.5.1 rendering fixes: one surface present per
rendered frame [BC-056] and baked snapshot images for animated groups [BC-055].
Raw logs and summaries are in `screenshots/hardware/v151/perf-z2465n/`.

| Action | FPS (median of 1 s windows) | Frame time avg / min / max (ms) | Stalls | PSS before -> after |
| --- | --- | --- | --- | --- |
| Roll 1 (1 die) | 112 | 10 / 0 / 37 | 0 | 58.3 -> 59.4 MB |
| Roll 10 (10 dice) | 65 | 14 / 0 / 37 | 0 | 60.5 -> 63.1 MB |
| Roll 40 (40 dice, 3x14 canvas) | 57 | 16 / 0 / 38 | 0 | 56.8 -> 75.6 MB |

For comparison, the v1.5.0 medians on the same device and exercise were
112 -> 104 (1 die), 11 (10 dice) and 12 fps (40 dice).

- **What moved the numbers: the present.** In DIRECT mode LVGL flushes once per
  invalidated area. The port ignored the area, copied the whole framebuffer and
  posted the surface on every call, so 10-40 moving groups meant dozens of
  surface posts per frame and the render loop stalled on the buffer queue. The
  port now posts once, on `lv_display_flush_is_last(disp)` [BC-056]. This is
  the dominant fix and it benefits every screen with many invalidated areas.
- **Baked groups cut the render work further.** The outermost animatable group
  of each assembly is snapshotted once into an ARGB8888 draw buffer and drawn by
  an `lv_image` sibling with the image widget's own rotation/scale/pivot API
  [BC-055]; nested visibility tracks re-snapshot their root once per change and
  nested transform/opacity tracks fall back to the live layer tree.
- **Refresh rate:** the panel still switched to 120 Hz while rolling (motion log
  `refreshHz=120.00001 frameInterval=8.333333ms`, pacing `interval=8.33ms`
  during the exercise and `16.67ms` after it). One die therefore reaches 112 fps
  median; 10 and 40 dice now hold 65 / 57 fps median at 60 Hz-equivalent budget
  with a 37-38 ms maximum frame and 0 stalls.
- **Memory:** a 60 s continuous Roll 40 run sampled with `dumpsys meminfo` stayed
  flat after warm-up: 57.0 MB before rolling, 71.9 MB at 15 s, 71.9 MB at 30 s,
  71.9 MB at 45 s and 71.9 MB at 60 s (the step includes the snapshot buffers,
  about 5.2 MB for 40 60 dp dice at 3x density).
- **What is not claimed:** these are software-rendered numbers on one device at
  1080x2392; a different density/panel or a larger number of simultaneously
  visible groups must be measured again.

### v1.5.0 - Z2465N (arm64-v8a, Android 16 / API 36, 1080x2392 @ 480 dpi)

The **Timeline Demo** screen (1005) with the release APK, 20 s of repeated taps
on Roll 1, Roll 10 and Roll 40 (24 taps about 0.9 s apart, so the 0.86 s roll
animation runs almost continuously). Raw logs and summaries are in
`screenshots/hardware/v150/perf-z2465n/`.

| Action | FPS (median of 1 s windows) | Frame time avg / min / max (ms) | Stalls | PSS before -> after |
| --- | --- | --- | --- | --- |
| Roll 1 (1 die) | 104 | 10 / 0 / 44 | 0 | 55.6 -> 56.1 MB |
| Roll 10 (10 dice) | 11 | 30 / 2 / 117 | 0 | 54.5 -> 60.0 MB |
| Roll 40 (40 dice, 3x14 canvas) | 12 | 30 / 0 / 158 | 0 | 54.5 -> 73.1 MB |

How to read these numbers:

- **Refresh rate is not fixed at 60 Hz while touched.** The panel switched to
  120 Hz as the rolling exercise began: `LvglMotionConfig` logged
  `refreshHz=120.00001 frameInterval=8.333ms`, `LVGLPort` received
  `refresh=120.0Hz interval=8.33ms` and paced at 8.33 ms. When the taps stopped
  it logged `refresh=60.0Hz interval=16.67ms` within ~2 s and paced at 16.67 ms
  again. The 1-die row therefore measures **120 Hz pacing** (median 104 fps over
  23 windows), extending the v1.4.3 observation that the ROM switches briefly:
  it holds the 120 Hz mode while the screen is continuously touched. The
  `IntervalMs` field in `summary.json` is the last pacing line, logged after
  the panel had returned to 60 Hz.
- **Groups are rendered through LVGL's software layer transform.** The cost
  scales with the number of *visible* animated groups, not with the 40 authored
  dice: at 3x density each 60 dp die that rotates/scales costs roughly 8 ms per
  frame, so 10 animated dice (10 visible) and 40 animated dice (about 16
  visible at the top of the 3x14 canvas) both settle at ~11-12 fps. One moving
  die stays at 104 fps. The bottleneck is the layer transform, not the timeline
  tick or the Kotlin side.
- **The timeline tick itself is cheap.** The native timer writes only properties
  that changed [BC-054]. A first version that wrote every property on every tick
  and raised `LV_INV_BUF_SIZE` to 256 was measured at 7 fps for 40 dice: many
  small invalidated areas cost one surface flush each, while LVGL's default
  32-entry buffer overflow produces one full-screen flush. The default buffer is
  kept. A baked group/layer cache is the next optimisation for multi-die
  animation; no layer-cache flag ships in 1.5.0. (Delivered in 1.5.1 together
  with the one-present-per-frame fix; see the v1.5.1 table above.)
- **Memory after animation is heap retention, not a per-frame leak:** the PSS
  increase matches the peak simultaneous layers (about 19 MB with 16 visible
  dice animated) and stays flat when rolls continue (checked over 60 s of
  continuous 40-dice rolls, see the QA notes).
- **What is not claimed:** these are software-rendered numbers on one device at
  1080x2392. No 60 fps figure is claimed for 10+ visible animated groups; a
  device with a different density/panel or a future layer cache must be measured
  again.

### v1.4.3 - Z2465N (arm64-v8a, Android 16 / API 36, 1080x2392 @ 480 dpi, 60 Hz)

45 s per screen, release APK, monitor warm-up excluded. The panel supports 90/120
Hz but this ROM keeps it at 60 (see the refresh-rate section below).

| Screen | FPS | Frame time avg / min / max (ms) | Stalls | Notes |
| --- | --- | --- | --- | --- |
| Dashboard (0) | 58 | 16 / 1 / 44 | 0 | 3475 frames in 60 s |
| App Demo (1000) | 58 | 16 / 0 / 44 | 0 | Kotlin DSL + drawing |
| Drawing (1003) | 59 | 16 / 6 / 34 | 0 | Frame callback + 1 Hz readout |
| Full bleed (1004) | 60 | 16 / 14 / 19 | 0 | No chrome, flat canvas |
| Game sample (5) | 58 | 16 / 14 / 43 | 0 | `targetFps` = 60 |

### v1.4.3 - F22Pro (arm64-v8a, Android 14 / API 34, 640x960 @ 240 dpi, 60 Hz)

45 s per screen, release APK, monitor warm-up excluded.

| Screen | FPS | Frame time avg / min / max (ms) | Stalls | Notes |
| --- | --- | --- | --- | --- |
| Dashboard (0) | 60 | 16 / 6 / 60 | 0 | 3540 frames in 60 s |
| App Demo (1000) | 60 | 16 / 6 / 26 | 0 | |
| Drawing (1003) | 59 | 16 / 13 / 38 | 0 | Frame callback + 1 Hz readout |
| Full bleed (1004) | 60 | 16 / 2 / 31 | 0 | |
| Game sample (5) | 60 | 16 / 6 / 26 | 0 | `targetFps` = 60 |

The two devices agree at ~16 ms per frame with zero stalls. The 60 ms maximum on
the F22Pro dashboard is one startup exception after the first measured window,
not a steady-state frame.
### v1.4.2 - F22Pro (arm64-v8a, Android 14 / API 34, 640x960 @ 240 dpi, 60 Hz)

| Screen | FPS | Frame time avg / min / max (ms) | Stalls | Notes |
| --- | --- | --- | --- | --- |
| Dashboard (0) | 60 | 16 / 4 / 28 | 0 | |
| App Demo (1000) | 60 | 16 / 6 / 26 | 0 | |
| Drawing (1003) | 58 | 16 / 13 / 33 | 0 | Frame callback + 1 Hz readout |
| Full bleed (1004) | 60 | 16 / 15 / 53 | 0 | |
| Game sample (5) | 60 | 16 / 2 / 30 | 0 | `targetFps` = 60 |

### Refresh-rate request on a 120 Hz-capable panel (v1.4.3)

A panel that *supports* 90/120 Hz is not the same as a panel that runs at that
rate, and the difference matters for every number above. This is what the
Z2465N (Android 16 / API 36, 1080x2392 @ 480 dpi) actually does:

| Step | Observation |
| --- | --- |
| Panel capability | `dumpsys display`: modes 60.0 / 90.0 / 120.00001 Hz, active mode 60.0 |
| App request | `LvglGame`: `refresh request: display mode 2 at 120.00001Hz` and `LvglSurfaceView`: `surface frame rate request: 120.00001Hz` |
| What the panel does | `Display.getRefreshRate()` reported **120.00001 Hz** for one re-poll (`LvglMotionConfig: ... refreshHz=120.00001 frameInterval=8.333333ms`, `LVGLPort: ROM motion received: ... refresh=120.0Hz interval=8.33ms`), then returned to 60.0 Hz within ~0.4 s |
| Sustained rate | 60 Hz: `dumpsys display` keeps `mActiveRenderFrameRate=60.0` and the render loop keeps `pacing: ... interval=16.67ms` |

Why the ROM refuses is visible on the device, not in this framework:

- `ro.surface_flinger.game_default_frame_rate_override=60` and
  `persist.sys.game.super.enable=0` cap a game's default frame rate.
- `settings get global ScreenRefreshRateController_resultFps` stays `60`; the
  vendor controller is the one deciding.
- `cmd game mode performance com.lvgl.sample` answers *"not supported by
  com.lvgl.sample"*: the vendor whitelist does not contain the sample.
- `cmd display set-user-preferred-display-mode 1080 2392 120` fails with a
  `SecurityException` inside the vendor's `UnisocDisplayManagerShellCommand`,
  so the mode cannot be forced from the shell either.

What this proves, and what it does not:

- **Proven:** `LvglMotionConfig`'s display listener follows a real rate change
  (60 -> 120 -> 60) and pushes the matching frame interval to native, so the
  scroll/throw math is re-based on the actual panel rate. Before v1.4.2 nothing
  re-polled on a mode change.
- **Not proven:** sustained 120 fps rendering. No 120 fps number appears in the
  tables, because none was measured. A device whose ROM honours the request
  (or that whitelists the app for high refresh) is expected to run the render
  loop at `interval=8.33ms`; that remains unmeasured here. [BC-044]
### v1.4.1 - Z2465N (arm64-v8a, Android 16 / API 36, 1080x2392 @ 480 dpi, 60 Hz)

| Screen | FPS | Frame time avg / min / max (ms) | Notes |
| --- | --- | --- | --- |
| Dashboard (0) | 58 | 16 / 2 / 177 | |
| App Demo (1000) | 58 | 16 / 2 / 190 | |
| Drawing (1003) | 59 | 18 / 9 / 9759 | Pre-stall-rule run: the 9.7 s maximum is the screen build |
| Full bleed (1004) | 60 | 16 / 11 / 91 | |
| Game sample (5) | 58 | 16 / 5 / 114 | `targetFps` = 60 |

Raw `LvglPerfMon` logs: `screenshots/hardware/v142/perf/` (v1.4.2) and
`screenshots/hardware/v141/perf/` (v1.4.1). The v1.4.2 rows come from two runs
of the same UI build: the drawing row was re-measured after the stall rule
landed, and the other four immediately before it. The rule changes only how a
gap is reported, not what the renderer does.

**The Z2465N was not connected for the v1.4.2 run**, so its rows are the last
recorded measurement on that device (v1.4.1) and are labelled as such. The
consequence is recorded as an open item: the v1.4.2 refresh-rate observer has
not been observed on a panel that supports 90/120 Hz (ROADMAP T-18), and both
measured panels run their 60 Hz mode.

**What the numbers say.** 58-60 FPS on a 60 Hz panel is the ceiling, and the
framework holds it on a 1080p/480 dpi device and on a 640x960/240 dpi one. No
screen reports a stall in v1.4.2. The drawing screen is the only one whose cost
is not trivial, and it is governed by the drawing's pixel area: repainting a
readout inside a 320 dp canvas cost ~17 ms per change, which is why the sample
updates its readout at 1 Hz — see the caveat in section 3.

Do not copy emulator numbers into this table. The CI emulator uses
`swiftshader_indirect` software rendering; its frame times say nothing about a
GPU-backed phone.

## 3. What to expect �?" qualitatively

- On a normal phone the UI is a single full-screen `SurfaceView` with a
  full-framebuffer copy and a BGRA�+'RGBA swap in the flush callback. Simple
  Material 3 screens (labels, buttons, cards) are inexpensive; the cost grows
  with overdraw, large animated windows and continuous animations.
- The render thread paces to one deadline derived from the display refresh
  rate (the ROM-polled `refreshHz`, ~16 ms by default) and ignores
  `lv_timer_handler()`'s requested period, so a static screen still wakes once
  per interval. `LvglGameActivity` requests the highest refresh mode at the
  current resolution on Android 11+; `targetFps` is advisory (clamped 30-144)
  and does not change the mode by itself.
- Native views above the surface (camera preview, map, Compose content) are
  composed by Android's window compositor. They do not go through LVGL's frame
  loop and can add latency and GPU work of their own; measure the hybrid/camera
  screen separately.
- **Pacing diagnostics.** `LVGLPort` logs `pacing: frames=�?� missed_deadlines=�?�
  interval=�?�ms` once per 60 frames. `missed_deadlines` counts the pacing
  deadlines the render loop skipped, i.e. frames it did not have time to
  produce; it is the honest explanation of "58 FPS on a 60 Hz panel" instead of
  a guess, and it is measured rather than assumed.
- **Animated canvas groups cost per visible group.** A timeline tick writes
  only changed properties [BC-054] and the surface is presented once per frame
  [BC-056]. Since v1.5.1 the outermost animatable groups are also baked into
  snapshot images [BC-055], which brought ten and forty rolled dice on the
  Z2465N from 11-12 fps to 65 / 57 fps median. The v1.5.1 measurements are in
  section 2.
- **A text update inside a canvas repaints the whole canvas.** A shape
  transform (rotationDeg) repaints only that shape's own layer, which is cheap;
  a text node is part of the canvas's layer, so changing its string repaints
  every pixel of the drawing. A 320 dp dial on the Z2465N cost ~17 ms per text
  repaint: updating a readout every frame halved the screen to 30 FPS, and the
  same screen runs at 58-60 FPS when the readout updates at 1 Hz. Keep
  per-frame values out of a canvas, or update them at a realistic rate.
- Release R8/JNI behaviour is verified by the release smoke test, but frame
  numbers from the debug APK are not transferable.

## 4. Caveats about the custom render thread

This framework does **not** use the platform `Choreographer` to drive LVGL.
That is a deliberate trade-off, not an oversight:

- `lv_timer_handler()` runs on a dedicated native thread paced by the display
  refresh-rate deadline. It is **not phase-locked to platform vsync**, so frames
  can be early or late relative to the display's compositor. A stable 60 FPS in
  the monitor does not guarantee perfectly even presentation.
- Frame times reported by the monitor measure the interval between
  `onFrameRendered()` calls, not GPU completion or display latency. There is no
  `Choreographer` frame-timeline integration and no GPU profiler hook.
- Two surfaces (LVGL plus a native overlay) are composited by the platform.
  Overlay updates are outside the monitor's view; measure them with system
  tools (`dumpsys gfxinfo`, Perfetto) if they matter.
- Touch is forwarded from the UI thread to JNI; callbacks return on the LVGL
  thread. Anything touching Android views must hop back to the UI thread
  (`runOnUiThread`), which adds a scheduling hop.
- v1.3.0 motion values are polled from ROM settings and framework durations
  ([motion.md](motion.md)). The polled refresh rate sets the render thread's
  frame interval (`frameIntervalUs`), in addition to shaping spring and
  transition timing, so record the polled scales next to each measurement row.
- The monitor is a debug aid. Do not gate app behaviour on its values or ship
  per-frame logging.

If your app needs precise frame scheduling, platform animation APIs, or deep
GPU profiling, consider using Compose/XML for that screen �?" see
[migration.md](migration.md). The framework supports a mixed app; it does not
claim to beat the platform toolkit at its own job.

