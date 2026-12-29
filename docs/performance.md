# Performance measurement and honest caveats

> Applies to v1.4.1. This page explains how to measure LVGL rendering with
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

- `getFps()` — frames per second over the last completed one-second window.
- `getFrameCount()` — frames since `start()`.
- `getStats()` — snapshot map with the keys above; frame times are in ms.
- `resetStats()` — clears frame-time statistics but keeps the frame count and
  the running flag.

**The engine drives the sink.** `LvglEngine` registers its native frame
bridge unconditionally when the native handle is created, and the bridge calls
`onFrameRendered()` on the render thread before the app's
`setFrameCallback()` listener runs. An app does not have to feed the monitor,
and must not add a second caller: a `postDelayed` loop on the UI thread counts
ticks rather than rendered frames and double-counts if the app also installs a
frame callback. The `wired-performance-caller` integration guard fails the
build if the bridge stops feeding the sink or is registered behind a
conditional. (A host that renders LVGL without creating an engine display — a
test harness — can still call the sink itself.)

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
& "D:\ASDK\platform-tools\adb.exe" install -r app\build\outputs\apk\release\app-universal-release.apk
& "D:\ASDK\platform-tools\adb.exe" shell setprop log.tag.LvglPerfMon I

# 1. Record the device configuration and the motion values actually polled.
& "D:\ASDK\platform-tools\adb.exe" shell wm size
& "D:\ASDK\platform-tools\adb.exe" shell wm density
& "D:\ASDK\platform-tools\adb.exe" shell settings get global animator_duration_scale
& "D:\ASDK\platform-tools\adb.exe" shell settings get global transition_animation_scale
& "D:\ASDK\platform-tools\adb.exe" shell settings get global window_animation_scale
& "D:\ASDK\platform-tools\adb.exe" shell dumpsys display | Select-String 'mRefreshRate'
& "D:\ASDK\platform-tools\adb.exe" logcat -d -s LvglMotionConfig

# 2. Clear old logs, start the measured screen, exercise it for ~60 s.
& "D:\ASDK\platform-tools\adb.exe" shell logcat -c
& "D:\ASDK\platform-tools\adb.exe" shell am start -n com.lvgl.sample/.MainActivity --ei SMOKE_SCREEN 1003 --ez PERF true
# ... interact for ~60 s ...

# 3. Dump the monitor. Capture one line per completed one-second window.
& "D:\ASDK\platform-tools\adb.exe" shell logcat -d -s LvglPerfMon
```

Keep the monitor's `start()`/`stop()` calls in the app around the measured
window; the engine's native frame bridge drives `onFrameRendered()` from the
render thread, so the numbers are rendered frames, not a UI-thread timer. Capture the logcat line
(`FPS: … | Avg: …ms | Min: …ms | Max: …ms | Total: … frames`) and `getStats()`
if the app surfaces it. For comparison, also capture the optional layout-lint
tag `LVGLLayout` and the engine tag `LvglEngine`. Repeat per screen and note the
device, Android version, ABI, refresh rate and motion scales alongside each row.

## 2. Results — measured on two physical devices (v1.4.1)

Measured 2026-12-29 with the **v1.4.1 release APK**
(`app-universal-release.apk`, versionCode 9), 60 s per screen after a 15 s
settle, one `LvglPerfMon` line per completed second. **FPS** is the median of
the completed one-second windows after the first two (the first windows include
the screen build). **Frame time** is the cumulative average / minimum / maximum
from the last line of the run; the maximum includes the initial screen build
because `start()` runs before the surface exists.

| Device (ABI) | Android | Mode | Screen | FPS | Frame time avg / min / max (ms) | Notes |
| --- | --- | --- | --- | --- | --- | --- |
| Z2465N, 1080x2392 @ 480 dpi (arm64-v8a) | 16 / API 36 | 60 Hz | Dashboard (0) | 58 | 16 / 2 / 177 | |
| Z2465N | 16 | 60 Hz | App Demo (1000) | 58 | 16 / 2 / 190 | |
| Z2465N | 16 | 60 Hz | Drawing (1003) | 59 | 18 / 9 / 9759 | Frame callback + 1 Hz readout |
| Z2465N | 16 | 60 Hz | Full bleed (1004) | 60 | 16 / 11 / 91 | |
| Z2465N | 16 | 60 Hz | Game sample (5) | 58 | 16 / 5 / 114 | `targetFps` = 60 |
| F22Pro, 640x960 @ 240 dpi (arm64-v8a) | 14 / API 34 | 60 Hz | Dashboard (0) | 60 | 16 / 6 / 157 | |
| F22Pro | 14 | 60 Hz | App Demo (1000) | 60 | 16 / 6 / 123 | |
| F22Pro | 14 | 60 Hz | Drawing (1003) | 58 | 17 / 13 / 5684 | Frame callback + 1 Hz readout |
| F22Pro | 14 | 60 Hz | Full bleed (1004) | 60 | 16 / 7 / 76 | |
| F22Pro | 14 | 60 Hz | Game sample (5) | 60 | 16 / 0 / 80 | `targetFps` = 60 |

Raw `LvglPerfMon` logs for every run: `screenshots/hardware/v141/perf/`.

**What the numbers say.** Both panels were in their 60 Hz mode, so 58-60 FPS is
the ceiling: the render thread is paced to the display and the framework is
keeping up on both a 1080p/480 dpi device and a 640x960/240 dpi one. The
maximums (76-190 ms) are the first frame after `start()`, which includes
building the screen; they are not steady-state stalls. The only screen whose
cost is not trivial is the drawing screen, and it is governed by the drawing's
pixel area: repainting a readout inside a 320 dp canvas (960 px square at
480 dpi) cost ~17 ms per change, which is why the sample updates its readout at
1 Hz — see the caveat in section 3.

Do not copy emulator numbers into this table. The CI emulator uses
`swiftshader_indirect` software rendering; its frame times say nothing about a
GPU-backed phone.

## 3. What to expect — qualitatively

- On a normal phone the UI is a single full-screen `SurfaceView` with a
  full-framebuffer copy and a BGRA→RGBA swap in the flush callback. Simple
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
GPU profiling, consider using Compose/XML for that screen — see
[migration.md](migration.md). The framework supports a mixed app; it does not
claim to beat the platform toolkit at its own job.
