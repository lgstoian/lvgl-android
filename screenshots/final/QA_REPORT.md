# Final Visual QA — capture v4 (nubia Z2465N, release 1.3.3)

**Scope:** All 14 PNGs in `screenshots/final/` (recaptured 2026-12-29 on the
nubia Z2465N, Android 16 / API 36, 1080x2392, 480 dpi) from the **1.3.3 release
APK**, plus the new `logcat.txt`.
**Method:** Every PNG reopened and visually inspected from disk with the image
reader. No files modified except this report.
**Verdict: PASS — 14 PASS / 0 FAIL.**

This capture set replaces v3, which was taken on the CI emulator. The device is
now a physical phone, so the dashboard shows real hardware facts and the camera
sample shows a live preview.

## Per-file verdicts

| File | Verdict | What is visible |
|---|---|---|
| `01_dashboard.png` | **PASS** | Clean dashboard. "DEVICE MAP" with live values: Android 16 (API 36), Z2465N, 480 dpi, Display 1080 x 2392, Camera 2, Modem Cellular, WiFi/BT on/on, Battery Li-Ion, Sensors 75, Audio Speaker+Phone, USB-C USB, SoC Ums9620_2h10, Memory 11 GB, Storage 224 GB. Every chip shows both its name and value with a clear margin (the value line used to touch the chip border). POWER panel, LCD %, refresh FAB bottom-right, no overlap. |
| `02_widget_showcase.png` | **PASS** | "Widget Showcase": BASIC CONTROLS (Button, Switch, Checkbox), VALUES (Slider, Progress, Arc), footer. The switch is now the correct physical size (it used to render ~2x too large). |
| `03_layout_showcase.png` | **PASS** | "Layout Showcase": six tiles A-F in a row-wrap layout, caption "Tiles wrap with LV_FLEX_FLOW_ROW_WRAP". No clipping. |
| `04_interactive_demo.png` | **PASS** | "Interactive Demo": the marker is visible in the content area; footer "The marker follows your finger". |
| `05_camera_sample.png` | **PASS** | "Camera Sample": the native preview overlay sits in its reserved band at the top with **no overlap**; "Tap preview to switch"; "Camera2 Preview"; live status; **Capture** button in the LVGL flow; DETAILS with all four rows (Preview = "native overlay"); footer "Live preview is a native overlay above this surface". |
| `06_game_sample.png` | **PASS** | "Game Sample": Score 0, target near the top-left, footer "Tap the circle to score". Baseline for `12`. |
| `07_launcher_sample.png` | **PASS** | "Launcher Sample": the installed-app list (Ad Privacy, Advancer AD20, AliExpress, …), footer "Tap an app to launch it". |
| `08_demo_showcase.png` | **PASS** | "Showcase": the 2x2 tile grid (Audio, System, Sensors, Config). |
| `09_app_demo.png` | **PASS** | "App Demo": "Built in Kotlin", Button/Taps, **Slider fully visible inside its card** (it used to be clipped by the card's bottom edge), Toggles switch + checkbox, Dropdown "Option A" / "Selected: 1". |
| `10_showcase_window.png` | **PASS** | The Audio window is open on a dimmed scrim: header "Audio", circular X close button, "Audio visualiser" with 12 level bars and the legend "Live levels: low / mid / high". |
| `11_showcase_closed.png` | **PASS** | The window is gone and the 2x2 tile grid is visible again, matching `08`. |
| `12_game_tapped.png` | **PASS** | "Game Sample": **Score 1** and the target relocated from the top-left (`06`) to the centre. |
| `13_licenses.png` | **PASS** | "Open source licenses": **LVGL 9.6.1** / MIT, AndroidX Apache 2.0, Kotlin Standard Library Apache 2.0, and the full privacy paragraph. |
| `14_dashboard_bottom.png` | **PASS** | Genuinely scrolled relative to `01`: the device map stays at the top and the demo list (Camera Sample, Game Sample, Launcher Sample, Showcase, App Demo) is reachable. FAB still bottom-right. |

## Crash / ANR findings

This device hides its logcat buffer from the shell user (a known OEM
behaviour, already handled by the dynamic harness), so `logcat -d` returns
nothing and the report is based on the platform's own record instead.

- **No app-scoped crash:** `ApplicationExitInfo` records only
  `reason=10 (USER REQUESTED) subreason=21 (FORCE STOP)` from the capture
  script's own `am force-stop`. No `FATAL`, `SIGSEGV` or tombstone.
- **No app-scoped ANR:** no `reason=6` (ANR) entry for `com.lvgl.sample`.
- **No `LVGLLayout` warnings** were reported while the screens were walked.

## Bottom line

**PASS.** All 14 release-APK screenshots were captured on the nubia Z2465N from
the 1.3.3 build, show no overlap, clipping or distortion, and the in-app licence
disclosure confirms LVGL 9.6.1. Safe to publish.
