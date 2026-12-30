# v1.4.3 hardware verification

Build: **v1.4.3** (versionCode 11), release APK
`app/build/outputs/apk/release/app-universal-release.apk`, installed with
`adb install -r`.

Devices:

| Device | SoC | Android | Panel | Role |
| --- | --- | --- | --- | --- |
| Z2465N (nubia) | Unisoc UMS9620 | 16 / API 36 | 1080x2392 @ 480 dpi, 60 / 90 / 120 Hz | dense layout, 1080p |
| F22Pro | MediaTek MT6768 | 14 / API 34 | 640x960 @ 240 dpi, 60 Hz | low-density layout |

Walk: `tools/dynamic-test.ps1 -ApkPath <release APK> -Variant release`, which
force-stops the app before every screen, so **every launch is a cold start**.

## What the walk now proves

Earlier walks captured a screen but never checked *which* screen. That hid three
real defects, which this release fixes:

1. **Requests made before the native handle existed were dropped** (BC-046). A
   cold start's `onCreateLvgl()` runs before the surface creates the display, so
   the requested screen was lost and the dashboard came up instead.
2. **Two app screens shared one id** (BC-047): Drawing and Licenses were both
   1001, and the Hybrid activity's second screen also used 1001. The
   process-wide registry replaced one tree with another.
3. **A surface-size rebuild reverted to the previous screen** (BC-048): hiding
   the status bar grows the SurfaceView (2216 -> 2392 px), which stops the render
   thread, clears the task queue and rebuilds. The rebuild read a pending request
   that had already been consumed, so it rebuilt the old screen.

Each capture is now accepted only when:

- the expected activity is the resumed activity (not just "the app"), and
- the native log contains `screen transition id=<expected>` for that launch.

Verified over 20 cold starts across five screens: 20/20 built the requested
screen. The two full walks below then passed every screen.

## Z2465N - 1080x2392 @ 480 dpi

| File | Screen | Verdict | Notes |
| --- | --- | --- | --- |
| `MainActivity.png` | Dashboard (0) | PASS | Device map: `1080 x 2392`, `Android 16 (API 36)`, SoC `Ums9620_2h10`, 11 GB, 224 GB, 2 cameras, 75 sensors. SoC wraps to two lines inside its chip; every other chip is one line. Power card and the three actions fit the 480 dp width. |
| `WidgetShowcaseActivity.png` | Widget showcase (1) | PASS | Button/switch/checkbox, slider/progress/arc, dropdown. Switch thumb is now near-white on the accent track. |
| `LayoutShowcaseActivity.png` | Layout showcase (2) | PASS | Tiles wrap 3 + 3, no clipping at 480 dpi. |
| `InteractiveDemoActivity.png` | Interactive (3) | PASS | Marker centred, captions in place. |
| `CameraSampleActivity.png` | Camera (4) | PASS (note 1) | Preview band 497x660 for the sensor aspect 0.753; status, Capture button and the DETAILS card all fit. |
| `GameSampleActivity.png` | Game (5) | PASS | Score, target, footer. |
| `LauncherSampleActivity.png` | Launcher (6) | PASS | App rows fit; footer pinned. |
| `showcase.DemoShowcaseActivity.png` | Showcase grid (7) | PASS | 2x2 tiles with accent bars and icons. |
| `AppDemoActivity.png` | App Demo (1000) | PASS | Button, slider, toggle, checkbox and dropdown; switch thumb now readable. |
| `DrawingSampleActivity.png` | Drawing (1003) | PASS | Dial, arc, ticks and hand; three captures 2 s apart differ. |
| `FullBleedSampleActivity.png` | Full bleed (1004) | PASS | No status bar, no app bar. |
| `showcase-grid.png` | Dashboard, showcase window closed | PASS | |
| `showcase-window.png` | Dashboard, showcase window open | PASS | |

## F22Pro - 640x960 @ 240 dpi

| File | Screen | Verdict | Notes |
| --- | --- | --- | --- |
| `MainActivity.png` | Dashboard (0) | PASS | All eight chips show name + value inside their border; no chip clipped at 240 dpi. |
| `WidgetShowcaseActivity.png` | Widget showcase (1) | PASS | Switch thumb near-white; every control fits 426 dp. |
| `LayoutShowcaseActivity.png` | Layout showcase (2) | PASS | 4 + 2 wrap, centred second row. |
| `InteractiveDemoActivity.png` | Interactive (3) | PASS | |
| `CameraSampleActivity.png` | Camera (4) | PASS (note 1) | Preview band letterboxed for the sensor aspect. |
| `GameSampleActivity.png` | Game (5) | PASS | |
| `LauncherSampleActivity.png` | Launcher (6) | PASS | |
| `showcase.DemoShowcaseActivity.png` | Showcase grid (7) | PASS | |
| `AppDemoActivity.png` | App Demo (1000) | PASS | |
| `DrawingSampleActivity.png` | Drawing (1003) | PASS | Frame captures differ. |
| `FullBleedSampleActivity.png` | Full bleed (1004) | PASS | |
| `showcase-grid.png`, `showcase-window.png` | Dashboard, showcase closed/open | PASS | |

## Notes and caveats

1. **The camera preview is scene-dark in the captures.** The lens faced a dark
   surface. The stream started (`Preview started on 0`, real aspect 0.7529 from
   the active array), the preview view is sized 497x660, and a still saved from
   the Capture button is a real sensor frame (near-black with sensor noise), so
   this is the scene, not a rendering fault. A camera preview surface can also be
   excluded from `screencap` by the platform.
2. **The launcher footer sits over the scrolled list** by design (pinned footer);
   the last visible row is not clipped by the card, it is behind the footer.
3. **The build tag is the device model** (e.g. `F22Pro`) - roadmap gap T-13, not
   changed in this release.
4. **Refresh rate**: the panel supports 90/120 Hz and the app now requests the
   highest mode on the window *and* on the surface, but the ROM keeps 60 Hz and
   whitelists apps for high refresh. See `docs/performance.md`; no 120 fps number
   is claimed.

## Performance

45 s per screen, release APK, warm-up excluded, `Stalls: 0` on every screen.
Full logs in `perf-z2465n/` and `perf-f22pro/`; the tables live in
[docs/performance.md](../../../docs/performance.md).
