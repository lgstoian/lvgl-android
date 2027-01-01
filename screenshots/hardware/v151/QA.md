# v1.5.1 hardware verification

Build: **v1.5.1** (versionCode 13), release APK
`app/build/outputs/apk/release/app-universal-release.apk`, installed with
`adb install -r`.

Device: **Z2465N (nubia)** - Unisoc UMS9620, Android 16 / API 36,
1080x2392 @ 480 dpi, panel modes 60 / 90 / 120 Hz (120 Hz while continuously
touched, 60 Hz when idle).

Screen under test: **Timeline Demo** (app screen 1005, `TimelineDemoActivity`),
opened from `MainActivity` with `--ei SMOKE_SCREEN 1005`.

## Captures

Rendering was re-checked after the baked snapshot cache [BC-055] and the
one-present-per-frame flush fix [BC-056]; the screens look the same as in v1.5.0
apart from being smooth.

| File | Scenario | Verdict | Notes |
| --- | --- | --- | --- |
| `TimelineDemoActivity.png` | Initial state | PASS | "Ready", 40 empty dice in the 3x14 canvas, buttons fit at 480 dpi. Baked snapshot images render the dice identically to the live tree. |
| `timeline-roll10-mid.png` | Roll 10, mid-animation | PASS | Status "Rolling 10 dice..."; consecutive device captures differ (nine dice at intermediate rotations, one already landing). |
| `timeline-roll10-landed.png` | Roll 10, after completion | PASS | "Landed: 1 ended, 0 cancelled"; dice 0-9 reveal their face. |
| `timeline-roll40-mid.png` | Roll 40, mid-animation | PASS | Status "Rolling 40 dice..."; visible rows rotated/scaled, clean antialiased edges, no clipping. |
| `timeline-roll40-landed.png` | Roll 40, after completion | PASS | "Landed: 1 ended, 0 cancelled"; every visible die shows its face in its cell. |
| `timeline-cancelled.png` | Roll 40, Cancel after ~120 ms | PASS | "Landed: 0 ended, 1 cancelled"; dice stay at the intermediate pose, no `AnimationEnd`. |
| `timeline-landscape.png` | Rotate to landscape | PASS | Activity rebuilds, buttons and status fit, canvas scrolls; no crash; portrait restored. |
| `timeline-reduced-motion.png` | Reduced motion | PASS | With `animator_duration_scale 0` the tap lands immediately: "Landed: 1 ended, 0 cancelled" with final poses and faces. |
| `timeline-resumed.png` | Roll 40, HOME after ~200 ms, return after 2 s | PASS | Resumes on `TimelineDemoActivity` at "Ready" with base poses; no stale timeline, no crash. |

## Accessibility

Accessibility is off on this device (`enabled_accessibility_services = null`,
`accessibility_enabled = 0`). A Roll 10 that lands logs
`LvglScreenReader: Announcement dropped: accessibility is off` and does not
crash (BC-053).

## Performance

20 s of repeated rolls per button (24 taps about 0.9 s apart), release APK,
`LvglPerfMon` one line per completed second. Raw logs and summaries:
`perf-z2465n/`. The tables and how to read them live in
[docs/performance.md](../../../docs/performance.md#v151---z2465n-arm64-v8a-android-16--api-36-1080x2392--480-dpi).

| Action | FPS (median) | Frame time avg / min / max (ms) | Stalls | PSS before -> after |
| --- | --- | --- | --- | --- |
| Roll 1 | 112 | 10 / 0 / 37 | 0 | 58.3 -> 59.4 MB |
| Roll 10 | 65 | 14 / 0 / 37 | 0 | 60.5 -> 63.1 MB |
| Roll 40 | 57 | 16 / 0 / 38 | 0 | 56.8 -> 75.6 MB |

- **Refresh rate:** cool-down after the exercise returned the panel to 60 Hz
  (`refreshHz=60.0 frameInterval=16.666666ms`, pacing `interval=16.67ms`);
  during the rolls the motion log and pacing show 120 Hz
  (`refreshHz=120.00001 frameInterval=8.333333ms`, pacing `interval=8.33ms`).
- **Memory plateau:** a 60 s continuous Roll 40 run stayed flat after warm-up:
  57.0 MB before rolling, 71.9 MB at 15 s, 71.9 MB at 30 s, 71.9 MB at 45 s and
  71.9 MB at 60 s `dumpsys meminfo com.lvgl.sample` TOTAL.
- **What changed since v1.5.0:** the surface is locked and presented once per
  rendered frame on `lv_display_flush_is_last(disp)` instead of once per
  invalidated area [BC-056], and the outermost animatable groups are drawn from
  cached snapshot images [BC-055]. Median FPS went from 104 / 11 / 12 to
  112 / 65 / 57 fps for 1 / 10 / 40 dice.

## Notes and caveats

1. **Canvases in the captures are still software-rendered**; the numbers are
   specific to this SoC and 1080x2392 panel. The v1.4.3 F22Pro row remains the
   last low-density measurement.
2. **Faces disappear on a new roll before landing**, because the face groups
   are reset to their built hidden state and only revealed at their landing
   visibility track; if a roll is cancelled mid-flight the dice keep the
   intermediate pose (see note in the v1.5.0 QA).
3. **The 120 Hz panel mode is ROM-driven**: the app follows the observed rate
   through `LvglMotionConfig`; it does not force the mode.
