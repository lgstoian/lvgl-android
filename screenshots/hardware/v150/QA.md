# v1.5.0 hardware verification

Build: **v1.5.0** (versionCode 12), release APK
`app/build/outputs/apk/release/app-universal-release.apk`, installed with
`adb install -r`.

Device: **Z2465N (nubia)** - Unisoc UMS9620, Android 16 / API 36,
1080x2392 @ 480 dpi, panel modes 60 / 90 / 120 Hz. The panel runs at 60 Hz idle
and switches to 120 Hz while the screen is continuously touched (see below).

Screen under test: **Timeline Demo** (app screen 1005, `TimelineDemoActivity`),
opened from `MainActivity` with `--ei SMOKE_SCREEN 1005`.

## Captures

| File | Scenario | Verdict | Notes |
| --- | --- | --- | --- |
| `TimelineDemoActivity.png` | Initial state | PASS | "Ready", 40 empty dice in the 3x14 canvas, Roll 1 / Roll 10 / Roll 40 and Cancel fit at 480 dpi. |
| `timeline-roll10-mid.png` | Roll 10, mid-animation | PASS | Status "Rolling 10 dice..."; two consecutive device captures differ (one die still visible at its landing pose, nine rotated mid-tumble). |
| `timeline-roll10-landed.png` | Roll 10, after completion | PASS | "Landed: 1 ended, 0 cancelled"; dice 0-9 show the result face, the rest stay empty. |
| `timeline-roll40-mid.png` | Roll 40, mid-animation | PASS | Status "Rolling 40 dice..."; the visible rows are rotated/scaled at different angles. |
| `timeline-roll40-landed.png` | Roll 40, after completion | PASS | "Landed: 1 ended, 0 cancelled"; every visible die reveals its face in its own cell (in-cell tumble, no overlap or clipping). |
| `timeline-cancelled.png` | Roll 40, Cancel 150 ms later | PASS | "Landed: 0 ended, 1 cancelled"; dice stay at the intermediate pose, and no `AnimationEnd` is counted for the cancelled timeline. |
| `timeline-landscape.png` | Rotate to landscape | PASS | The activity rebuilds for the new configuration: title, Roll buttons, Cancel and the "Ready" status fit the landscape width; the canvas scrolls below them. No crash; portrait restored. |
| `timeline-reduced-motion.png` | Reduced motion | PASS | With `settings put global animator_duration_scale 0` the polled config logs `animatorScale=0.0`; 350 ms after tapping Roll 40 the status already reads "Landed: 1 ended, 0 cancelled" with the final poses and faces. One `AnimationEnd` is emitted and no timer runs. |
| `timeline-resumed.png` | Roll 40, HOME after 250 ms, return after 2 s | PASS | The activity resumes on `TimelineDemoActivity`; the rebuilt screen starts at "Ready" with base poses. The timeline from the paused session is not resumed or leaked and no crash occurs. |

## Accessibility

`settings get secure enabled_accessibility_services` is `null` and
`accessibility_enabled` is `0` on this device. A Roll 10 that lands in that
state logs

```
LvglScreenReader: Announcement dropped: accessibility is off
```

and the app does not crash. Before the BC-053 fix the same path threw
`IllegalStateException: Accessibility off` from `AccessibilityManager` on API 36
and took the sample app down on the first landed roll. `LvglScreenReaderTest`
covers both the off and on states with Robolectric; TalkBack itself is not
installed on this device, so the spoken announcement was not exercised on
hardware.

## Performance

20 s of repeated rolls per button (24 taps about 0.9 s apart, so the 0.86 s
timeline runs almost continuously), release APK, `LvglPerfMon` one line per
completed second. Raw logs and summaries: `perf-z2465n/`. The tables and how to
read them live in [docs/performance.md](../../../docs/performance.md#v150---z2465n-arm64-v8a-android-16--api-36-1080x2392--480-dpi).

| Action | FPS (median) | Frame time avg / min / max (ms) | Stalls | PSS before -> after |
| --- | --- | --- | --- | --- |
| Roll 1 | 104 | 10 / 0 / 44 | 0 | 55.6 -> 56.1 MB |
| Roll 10 | 11 | 30 / 2 / 117 | 0 | 54.5 -> 60.0 MB |
| Roll 40 | 12 | 30 / 0 / 158 | 0 | 54.5 -> 73.1 MB |

- **Refresh rate:** the panel stayed at 120 Hz throughout each rolling exercise
  (`LvglMotionConfig: refreshHz=120.00001 frameInterval=8.333333ms`,
  `LVGLPort: ROM motion received ... refresh=120.0Hz interval=8.33ms`, pacing
  `interval=8.33ms`) and dropped back to 60 Hz within ~2 s after the last tap
  (`refresh=60.0Hz interval=16.67ms`). The 1-die row is therefore a 120 Hz-paced
  measurement.
- **Memory plateau:** a 60 s continuous Roll 40 run sampled with
  `dumpsys meminfo com.lvgl.sample` stayed flat after the first layers were
  allocated - 55.4 MB before rolling, 70.7 MB at 15 s, 70.7 MB at 30 s, 70.7 MB
  at 45 s and 70.7 MB at 60 s. The step is the peak of simultaneous software
  layers retained by the allocator, not a per-frame leak.
- **Limit:** 10-40 visible animated groups settle at ~11-12 fps in the 1.5.0
  software renderer at 1080x2392; the cost is per visible transformed group
  (~8 ms), not per authored die or per timeline tick. A baked group/layer cache
  is the recorded next optimisation for multi-die motion (BC-054).

## Notes and caveats

1. **Cancelled timelines keep the intermediate pose.** `cancelAnimations()`
   stops the timer and emits `AnimationCancelled`; it does not jump to the final
   frame. The demo's next roll resets every group to its built pose first.
2. **A rebuilt screen does not receive stale timeline events.** Returning from
   HOME rebuilds the app screen from its registered tree and cancels any timeline
   silently (no `AnimationCancelled` for teardown, by design).
3. **No second device:** the F22Pro (Android 14, 640x960 @ 240 dpi) was not
   connected for this pass, so the v1.5.0 tables are Z2465N-only; the v1.4.3
   F22Pro rows remain the last low-density evidence.
