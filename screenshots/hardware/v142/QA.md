# Visual and behaviour QA — v1.4.2 (F22Pro)

**Scope:** every screen in the sample app, captured from the **v1.4.2 release
APK** (`app-universal-release.apk`, versionCode 10) and inspected from disk after
capture.

**Device:** F22Pro, Android 14 / API 34, 640x960 @ 240 dpi, arm64-v8a, 60 Hz
(single display mode), `ro.build.characteristics=default`.

**The Z2465N (API 36, 1080x2392 @ 480 dpi) was not connected for this run**, so
it is not part of the v1.4.2 evidence. Its v1.4.1 captures remain in
[`../v141/`](https://github.com/lgstoian/lvgl-android/tree/master/screenshots/hardware/v141)
and are labelled as such there. Consequences:

- the 1080p/480 dpi layout was not re-captured for v1.4.2;
- the v1.4.2 refresh-rate observer could not be observed on a 90/120 Hz panel
  (ROADMAP **T-18**), and the F22Pro has only one 60 Hz mode, so the forced
  high-refresh run could not be performed.

**Method:** `tools/dynamic-test.ps1 -Variant release` (full walk: every activity
through `MainActivity`'s `SMOKE_SCREEN` hop, one fresh process per screen) plus
targeted captures for the dashboard list, the App Demo drawing card and the
licence screen. Every PNG below was opened and reviewed. The walk also asserts
no crash/ANR (`ApplicationExitInfo`), no `LVGLLayout` warning, `LVGL initialised`,
`Showcase built: 4 tiles`, every app screen launched, the showcase window opened,
and that the drawing hand moves between two captures (the frame callback is
alive in the release artifact).

## Defects fixed in v1.4.2 and covered by this pass

1. **Peripheral chips overflowed their row in landscape** (found by the new
   native layout matrix at 1280x800@240): a plain `lv_obj` defaults to a
   percentage width, which resolved against the padded panel instead of the
   wrap row, so each chip became 480 px wide inside a 438 px row. Chips are now
   content-sized.
2. **`HybridSampleActivity` had no entry point**: it was in the resolver but no
   dashboard row or screen started it, so the hybrid sample was only reachable
   through the test harness. It now has a dashboard row
   (`02_dashboard_demos.png`).
3. **16 KB page alignment**: the native libraries now link with
   `-Wl,-z,max-page-size=16384` (Play requires it from November 2025).
   `llvm-readelf -l` shows `LOAD ... 0x4000`.
4. **Accessibility click reporting**: both surface views call `performClick()`
   on `ACTION_UP`.

## Per-screen verdicts

`PASS` = correct content, no overlap, no clipping, no stray scrollbar or
out-of-bounds element, and no `LVGLLayout` warning for that screen.

| File | Screen | Verdict | Notes |
| --- | --- | --- | --- |
| `01_dashboard.png` | Dashboard (0) | PASS | Device map with live values (`640 x 960`, `Android 14 (API 34)`, SoC `MediaTek Dimensity`, 6 GB, 108 GB, 2 cameras, 20 sensors). Every chip shows both lines inside its border. |
| `02_dashboard_demos.png` | Dashboard, demos list | PASS (note 1) | All eleven rows reachable, including the new `Hybrid` row; see note 1 for the end-of-list clearance. |
| `03_widget_showcase.png` | Widget showcase (1) | PASS | Controls and values fit 426 dp of width. |
| `04_layout_showcase.png` | Layout showcase (2) | PASS | 4 + 2 tiles wrap, footer visible. |
| `05_interactive_demo.png` | Interactive (3) | PASS | Marker and captions in place. |
| `06_camera_sample.png` | Camera (4) | PASS | Preview band sized for the sensor aspect; the scene is dark because of what the lens faced, not a rendering fault. |
| `07_game_sample.png` | Game (5) | PASS | Score, target, footer. |
| `08_launcher.png` | Launcher (6) | PASS | Rows fit, chevrons aligned, footer pinned. |
| `09_showcase.png` | Showcase (7) | PASS | 2x2 tile grid. |
| `10_showcase_window.png` | Showcase window | PASS | Window opens on the density-aware tap; scrim, header, bars, legend inside the panel. |
| `11_app_demo.png` | App Demo (1000) | PASS | Button/slider/toggles/dropdown readable at 240 dpi. |
| `12_app_demo_drawing_card.png` | App Demo, drawing card | PASS | Card fully reachable at maximum scroll; caption readable. |
| `13_drawing.png` | Drawing (1003) | PASS | Dial + gauge arc + rotated hand; the readout shows whole seconds (1 Hz update). |
| `14_full_bleed.png` | Full bleed (1004) | PASS | No status bar, no app bar; text wraps inside the 16 dp gutter. |
| `15_licenses.png` | Licences (1001) | PASS | All entries and the privacy paragraph wrap. |

## Notes (cosmetic, deliberate)

1. **The sidebar reserves the FAB clearance at the end.** At maximum scroll the
   last demo row is followed by the FAB's clearance (88 dp on this device), so
   the list ends with empty sidebar. Nothing overlaps, every row is reachable and
   the layout lint is clean; the native layout matrix asserts the gap equals the
   clearance rather than treating it as a defect.
2. **The camera preview is scene-dark** because of what the lens faced; the log
   confirms the camera opened and the stream started.
3. **The showcase window is tall on a 960 px screen** (its designed 80 % height);
   content is top-aligned with spare room below.

## Performance

`perf/f22pro/` holds the raw `LvglPerfMon` logs and `summary.json`. The numbers
are in `docs/performance.md` §2. The drawing row was re-measured after the stall
rule: 58 FPS, 16 / 13 / 33 ms, zero stalls.
