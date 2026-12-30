# Visual and behaviour QA — v1.4.1 (two physical devices)

**Scope:** every screen in the sample app, captured from the **v1.4.1 release
APK** (`app-universal-release.apk`, versionCode 9) on two physical devices, and
inspected from disk after capture. This set replaces nothing; the older
`screenshots/final/` (v4) and `screenshots/hardware/v130/` captures stay as
history for their releases.

**Method:** `tools/dynamic-test.ps1 -Variant release` (full walk: every activity
through `MainActivity`'s `SMOKE_SCREEN` hop, one fresh process per screen) plus
targeted captures for the dashboard list, the App Demo drawing card and the
licence screen. Each PNG below was opened and reviewed. The walk also asserts
no crash/ANR (`ApplicationExitInfo`), no `LVGLLayout` warning, `LVGL initialised`
and `Showcase built: 4 tiles`.

| | Z2465N | F22Pro |
| --- | --- | --- |
| Android | 16 / API 36 | 14 / API 34 |
| Display | 1080 x 2392, 480 dpi | 640 x 960, 240 dpi |
| ABI | arm64-v8a | arm64-v8a |
| Refresh mode measured | 60 Hz (120/90 available) | 60 Hz (only mode) |
| Dynamic colour | Material You (orange seed) | Material You (orange seed) |

The pair is deliberate: the same dp layout at 480 dpi and at 240 dpi is where
fixed pixel budgeting breaks, and the 240 dpi device is the one that exposed the
defects below.

## Defects found by this pass (all fixed in v1.4.1)

1. **Device-map chip values clipped** (`demo_ui.cpp`, `draw_map_chip`). On
   640x960@240dpi the second line of a schematic chip was pushed under the
   chip's bottom border and rendered as a sliver ("Memory 6 CB", "Storage
   108 CB"). The chip now falls back to a single centred row when two line
   heights do not fit, and the two-line path keeps a real horizontal inset so a
   value cannot touch the rounded border. `fit_chip_line()` also reserves 2 px
   of slack for the DOTS measurement.
2. **Full-bleed text ran past the screen** (`lvgl_ui.cpp`, `ui_build_app_screen`).
   With `fullBleed = true` the content is not inside a scaffold, so a text
   column could be wider than the display; the first glyph of the sample's
   headline was cut on the small device. Every root child is now capped at the
   screen width minus a 16 dp gutter, so text wraps; a drawing with an explicit
   size (a canvas) is under the cap and keeps its size. Regression test:
   `native-tests` `full_bleed_caps_text_width`.
3. **The drawing sample ran at half rate** (`DrawingSampleActivity`). Updating
   the readout every frame repainted the whole 320 dp canvas layer (~17 ms), so
   the screen sat at 30 FPS while every other screen held 58-60. The readout now
   updates at 1 Hz (a realistic watch-face rate) and the screen holds 58-60 FPS
   on both devices. Recorded as a caveat in `docs/performance.md`.

Also fixed while verifying this pass, because the walk produced *false* results
on a device that silences logs: `tools/dynamic-test.ps1` now re-enables its own
log tags (`setprop log.tag.LVGLLayout I`, …) so the engine markers and the
layout lint are real evidence on such devices, and the showcase-tile tap follows
the density class instead of one hard-coded pixel pair (it missed the tile at
240 dpi, so the "window open" capture was a second grid shot).

## Per-screen verdicts

`PASS` = correct content, no overlap, no clipping, no stray scrollbar or
out-of-bounds element, and no `LVGLLayout` warning for that screen.

### Z2465N (1080x2392, 480 dpi)

| File | Screen | Verdict | Notes |
| --- | --- | --- | --- |
| `01_dashboard.png` | Dashboard (0) | PASS | Device map with live values (`1080 x 2392`, `Android 16 (API 36)`, SoC `Ums9620_2h10`, 11 GB, 224 GB, 2 cameras, 75 sensors); every chip shows name + value inside its border. |
| `02_dashboard_demos.png` | Dashboard, demos list | PASS | `Launcher Sample`, `Showcase`, `App Demo`, **Drawing**, **Full Bleed** rows, each with icon + chevron; the new rows are inside the card and fully tappable. |
| `03_widget_showcase.png` | Widget showcase (1) | PASS | Basic controls + values; switch and checkbox at physical size. |
| `04_layout_showcase.png` | Layout showcase (2) | PASS | Six tiles wrap inside the card. |
| `05_interactive_demo.png` | Interactive (3) | PASS | Marker centred, footer in place. |
| `06_camera_sample.png` | Camera (4) | PASS | Native preview overlay letterboxed above the LVGL band; status and `Capture` visible; details scroll. |
| `07_game_sample.png` | Game (5) | PASS | Score, target and footer. |
| `08_launcher.png` | Launcher (6) | PASS | Installed-app rows scroll; footer pinned below. |
| `09_showcase.png` | Showcase (7) | PASS | 2x2 tile grid. |
| `10_showcase_window.png` | Showcase window | PASS | Dimmed scrim, `Audio` header, close affordance, 12 level bars, legend. |
| `11_app_demo.png` | App Demo (1000) | PASS | Heading, button card, slider card, toggles, dropdown; text wraps at the card width. |
| `12_app_demo_drawing_card.png` | App Demo, drawing card | PASS | Drawing card fully reachable at maximum scroll; `drawn with canvas shapes` caption fits. |
| `13_drawing.png` | Drawing (1003) | PASS | Full-bleed dial: radial face, 12 ticks, gauge arc, rotated hand, 1 Hz readout. |
| `14_full_bleed.png` | Full bleed (1004) | PASS | No status bar, no app bar; text block inside the 16 dp gutter. |
| `15_licenses.png` | Licences (1001) | PASS | LVGL/AndroidX/Kotlin entries and the privacy paragraph fit. |

### F22Pro (640x960, 240 dpi)

| File | Screen | Verdict | Notes |
| --- | --- | --- | --- |
| `01_dashboard.png` | Dashboard (0) | PASS | Chips now show both lines (`MediaTek Dimensity`, `6 GB`, `108 GB`, `Speaker+Phone`) without clipping. |
| `02_dashboard_demos.png` | Dashboard, demos list | PASS (note 1) | `Full Bleed` row present and tappable; see note 1 for the blank tail after the last row. |
| `03_widget_showcase.png` | Widget showcase (1) | PASS | Controls and values fit the 426 dp width. |
| `04_layout_showcase.png` | Layout showcase (2) | PASS | 4 + 2 tiles wrap, footer visible. |
| `05_interactive_demo.png` | Interactive (3) | PASS | Marker and captions in place. |
| `06_camera_sample.png` | Camera (4) | PASS | Preview band sized 248x330 px for a 0.75 sensor aspect; the scene itself is dark (the device was pointed at a dark surface), not a rendering fault. |
| `07_game_sample.png` | Game (5) | PASS | Score, target, footer. |
| `08_launcher.png` | Launcher (6) | PASS | Rows fit; chevrons aligned. |
| `09_showcase.png` | Showcase (7) | PASS | 2x2 grid. |
| `10_showcase_window.png` | Showcase window | PASS | Window opens on the density-aware tap; scrim, header, bars, legend all inside the panel. |
| `11_app_demo.png` | App Demo (1000) | PASS | Button/slider/toggles/dropdown readable at 240 dpi. |
| `12_app_demo_drawing_card.png` | App Demo, drawing card | PASS | Drawing card reachable at maximum scroll; caption readable. |
| `13_drawing.png` | Drawing (1003) | PASS | 320 dp dial fits 426 dp of width; no clipping. |
| `14_full_bleed.png` | Full bleed (1004) | PASS | Text wraps inside the gutter; nothing runs past either edge. |
| `15_licenses.png` | Licences (1001) | PASS | All entries and the privacy paragraph wrap. |

## Notes (cosmetic, not fixed in v1.4.1)

1. **Trailing blank area at the end of the dashboard sidebar on 640x960.**
   Scrolling the dashboard to the very end leaves ~130 dp of empty sidebar below
   the last demo row. Follow-up: this is the **deliberate FAB clearance** (the
   sidebar pads its bottom by the floating button's inset so the last row is
   never covered); [v142/QA.md](../v142/QA.md) records the contract and the
   native layout matrix asserts it.
2. **Camera preview is scene-dark on the F22Pro.** The log confirms the camera
   opened and started (`Preview started on 0`), and the aspect is correct; the
   captured frame is dark because of what the lens faced.
3. **The showcase window occupies most of a 960 px screen.** It is the designed
   80 % height; content is top-aligned with spare room below on short devices.

## Performance

`perf/z2465n/` and `perf/f22pro/` hold the raw `LvglPerfMon` logs and
`summary.json` for the five measured screens. The numbers are in
`docs/performance.md` §2.
