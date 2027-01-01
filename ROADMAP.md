# LVGL Android Framework - Development Roadmap

> Revised: 2027-01-01
> Current release: v1.5.1 (versionCode 13)
> Next milestone: v1.6.0 - image pipeline, per-screen lint opt-out, glyph lint
> for drawing text
> This document is a plan, not a changelog. Release history lives in
> [CHANGELOG.md](CHANGELOG.md) and the v1.0.0-v1.3.1 tags.

## Mission

Make LVGL a first-class, small and efficient UI surface inside ordinary
Android apps: one rendering path you can adopt screen by screen, with
Kotlin-first APIs, without giving up the platform.

## Product principles

1. **Correctness before surface area.** A crash, a data race or a leak outranks
   a new widget.
2. **Verify the artifact that ships.** Every gate fails closed on missing or
   malformed input, and the shipped APK/AAB is what gets tested.
3. **Documentation is part of the product.** A claim is true, marked as
   pending, or deleted - never aspirational.
4. **Interop and escape hatches are first-class.** LVGL beside native views,
   incrementally, with a way back to Compose/XML.
5. **One source of truth per value** (version, wire format, AVD name,
   copyright text).
6. **Bound every wait** and fall back loudly.
7. **Measure, don't assert.** Performance numbers come from a hardware run.
8. **No feature removals.** Existing features are preserved and enhanced.

## Hard rules

- No duplication: single source of truth for each component.
- No feature removals: all existing features preserved and enhanced.
- All app types: activities, IME, launchers, games, camera.
- Material theme: full Material 3 implementation.
- DPI adaptation: dynamic scaling and orientation handling.
- Multiwindow: full multiwindow + foldable + PiP support.
- LVGL version updates via Git submodule.

## Where we are

Shipped and proven:

- Process-wide engine, owner-scoped display rebinding and a dedicated render
  thread.
- Built-in screens, the `LvglUi` Kotlin DSL, the Material 3 component kit and
  the tonal palette.
- Drawing shapes in the DSL (`canvas` + `circle`/`rect`/`line`/`arc`/`polygon`/
  `text`, `LvglPaint` fills, per-shape rotation/pivot/scale), a render-thread
  frame callback, and full-bleed app screens.
- Activities, IME, launcher, game and camera app types.
- Accessibility node bridge for app screens (ids >= 1000).
- Hybrid interop sample.
- Release gates, size budget and Google Play compliance checks.
- A host-side native test harness with a tracking allocator (CI runs it under
  AddressSanitizer).

Known weaknesses (from the December 2026 full audit):

- Heap corruption was observed in a release-only, intermittent crash during the
  full release walk; the layout-lint stale-root cause is fixed and two full
  walks plus CI subsequently passed, but sanitizer coverage on device is still
  missing.
- Thread-safety and lifecycle contracts are stronger in the docs than in the
  code; most of the audit's findings are fixed, the verification is not.
- Tests concentrate on guards; several public classes still have no
  behavioural test.
- Performance is now measured (two physical devices in v1.4.1), but the custom
  render thread is still not vsync phase-locked; only the numbers are.

## How work is chosen

Priority:

- **P0** - crash, memory corruption, security, or a broken release artifact.
- **P1** - incorrect behaviour, a broken contract, or false documentation.
- **P2** - polish, performance evidence, adoption.

Sequencing rules:

- P0 fixes ship in a patch release before any new feature.
- A detector lands with a canary ([BC-014, BC-037](docs/agent-breadcrumbs.json)).
- Docs change in the same PR as the behaviour.
- A phase is done only when its acceptance criteria run in CI.

## Phases 27-36 (the audit plan)

Phases 1-26 (v1.0.0-v1.3.0) are complete and are not repeated here; see
[CHANGELOG.md](CHANGELOG.md). The phases below come from the December 2026
audit and continue the numbering.

### Phase 27 - Memory safety and crashes (P0) - IN PROGRESS

Work:

- Snackbar timer use-after-free on the action path (fixed).
- Camera capture callbacks guarded against a closed reader and a failing
  `setRepeatingRequest`; a still capture pending on a released session now
  completes with `null` (fixed).
- LVGL init flag reset after `lv_deinit`; render thread detaches from the JVM
  (fixed).
- Layout-report JSON bounds and the report timeout race (fixed).

Still open: an on-device sanitizer soak of every screen, and a reproducer test
for the snackbar path (the native harness now exists for it).

### Phase 28 - Threading and lifecycle contracts (P0/P1) - IN PROGRESS

Work:

- `LvglUi` registry thread-safe; `LvglEngine.initialize()`/`shutdown()`/screen
  registration synchronized; listeners, device info and screens replayed after
  init (fixed).
- Primary-pointer tracking so a secondary finger cannot release LVGL's touch
  point (fixed).
- Motion opt-out no longer pushes values or keeps the observer; refresh rate
  read through `DisplayManager` (fixed).
- `ConfigurationManager` copies its configuration; `DisplayMetricsManager`
  uses the activity context (fixed).
- IME surface and App Demo / Licenses screens released on destroy (fixed).
- Accessibility provider returns truthful action results, tracks
  accessibility focus and no longer crosses JNI per query (fixed).

Still open: a concurrency stress test and lifecycle tests for stale-owner
deinit and re-initialization.

### Phase 29 - Release integrity (P0) - DONE

Keystore resolved against the root project and a missing one fails the build;
the release workflow rejects a debug certificate, derives notes from the tag,
checks tag == `lvgl.versionName`, and runs the size budget and
`lintVitalRelease`; CI builds the AAB; keystores and workflow outputs are
ignored; checksums no longer include themselves.

### Phase 30 - Documentation truth pass (P1) - DONE

Every "applies to" version, measured size, module path, renamed API and stale
AI-context entry has been reconciled with the code, including the in-app LVGL
licence notice and the camera privacy wording.

Still open: a `docsConsistency` guard that fails when `gradle.properties` and
the governance docs disagree.

### Phase 31 - Test depth (P1) - IN PROGRESS

Done: `DpiManagerTest` rewritten with Robolectric (and the size-class bug it
hid fixed), JUnit assertions in `GestureLogicTest`, isolated `LvglUiTest`,
explicit/auto node-id collision fixed, crash-pattern detector hardened, the
`setContentView` guard scoped to `LvglActivity` subclasses across both source
trees.

Still open:

- Robolectric coverage for `LvglNodeAccessibilityProvider` and
  `ConfigurationManager`.
- Play-compliance canaries for every detector branch (shrink resources, backup
  and locale attributes, `<queries>`, MainActivity filter, backup XML content,
  privacy/licence files).
- A real `LvglActivity`/engine lifecycle instrumented test (the current ones
  test `DpiManager` and `initialize()` only).
- Deduplicate the repo-root locator (eight copies) and the `assertClean` helper.
- Generator test: respect the AGP/SDK guard and stop locking the file set.

### Phase 32 - Frame pacing and performance evidence (P1)

- Decide the pacing model: align LVGL refresh/indev timers with
  `frameIntervalUs`, or clamp motion math to `LV_DEF_REFR_PERIOD`
  (`lv_conf.h`, `lvgl_port.cpp`).
- Run the hardware measurement and fill the `docs/performance.md` table.
- Consider baseline profiles once numbers exist.

### Phase 33 - Public API contracts (P1) - IN PROGRESS

Done: performance monitor reset, charging status, package-replacement
callbacks, nullable `captureFrame`, non-empty SoC name, dp rounding,
action-pointer coordinates, gesture pointer index.

Still open: `targetFps` semantics, `LvglLog` facade consistency, dead code
(`TouchEvent`, unused fields), `FloatArray` data-class equality, and the
undocumented public types in `docs/public-api.md`.

### Phase 34 - Accessibility completion (P1)

- Bounds fidelity, text/scroll semantics and the event stream beyond the
  current virtual-node bridge.
- A per-screen native-fallback matrix and a TalkBack manual test script.

### Phase 35 - Interop and developer experience (P1)

- Hybrid sample entry point and resolver gaps; `MainActivity` config handling.
- Template/generator: one version source, 64-bit ABI note, AndroidX note,
  overwrite protection (done), package validation (done).
- Refresh the quickstart.

### Phase 38 - Animated assembly performance (P1) - DONE (v1.5.1)

- Baked snapshot cache for animatable canvas groups with nested-visibility
  re-snapshot and a live fallback for nested transforms. [BC-055]
- One surface present per rendered frame instead of one per invalidated area:
  the 0.86 s roll moved from 11-12 fps to 57-65 fps median on the Z2465N. [BC-056]
- Native tests for the baked cache pixels, visibility refresh and fallback;
  hardware QA and perf evidence in `screenshots/hardware/v151/`.

### Phase 37 - Animated assemblies (P1) - DONE (v1.5.0)

- Transformable canvas groups (`LvglNode.Group`), nested and transformable as
  one layer, which closed T-12.
- Native timelines (`LvglTimeline`, `LvglUi.playAnimation`) with completion and
  cancellation events, reduced-motion landing and per-screen cancellation.
- Full-height roots (`fill`) and growing spacers, plus a fix for filling
  buttons in a flex row.
- Shared Play rules in `build-logic` with a `playCompliance` task for consumer
  apps, and a font-coverage guard for `strings.xml`.
- Evidence: the Timeline Demo screen in the sample app, the native timeline and
  layout tests (ASan), and the hardware walk on the Z2465N.

### Phase 36 - LVGL currency (P2, not part of this release)

- Evaluate LVGL 9.7, bump the submodule, re-run all guards and the hardware
  smoke, and document API changes.

## Later (unscheduled bets)

- Compose wrapper (`LvglView` composable).
- Baseline profiles and Macrobenchmark.
- Multi-window/foldable test matrix on devices.
- Golden-image tests for native screens.
- Maven Central publishing.
- A device sanitizer job in CI.
- Gesture recognizer unification.
- A real IME keyboard sample.
- A native frame callback for `LvglPerformanceMonitor`.

## Known gaps (T-xx)

Found by building a real app (a watch face) on the framework. Recorded here so
the next agent finds them; they are not silently dropped.

| ID | Gap | Where |
| --- | --- | --- |
| T-01 | No image pipeline: no decoder compiled, no filesystem driver, no way to get pixels in. `src/libs/**` is not in the CMake glob. | `lv_conf.h`, `CMakeLists.txt` |
| T-09 | `lv_scale` is compiled but not exposed in the DSL. | `lvgl_ui.cpp` |
| T-11 | No per-screen accessible summary, so TalkBack cannot announce a clock's time. | `LvglNodeAccessibilityProvider` |
| T-13 | The status-bar title is the device model and cannot be set per app. | `demo_ui.cpp` |
| T-15 | The layout lint's per-screen opt-out is still C++-only; a drawing screen cannot silence it from Kotlin. | `demo_ui.cpp`, `LvglUi` |
| T-17 | `LvglActivity.onCreate` calls `onCreateLvgl()` from inside `super.onCreate()`, so an app cannot use `lateinit` for anything `onCreateLvgl` touches. | `LvglActivity.kt` |

T-12 (group node) is done in v1.5.0 as transformable canvas groups with native
timelines.

T-04/T-05/T-06 (template Play readiness, the per-module Play gate, template
desugaring) and T-18 are done. T-18's outcome is narrower than "120 fps works":
the observer follows a real 60 -> 120 -> 60 change and the framework now requests
the rate on the surface as well as the window, but the Z2465N's ROM keeps the
panel at 60 Hz (game whitelist), so no 120 fps number is claimed.

T-14 (drawing shapes can be made clickable via `canvas(onClick = ...)`), T-16
(the template's `.gitignore`) and the v1.4.2 release-engineering items are done.

## Non-goals

- Replacing Compose/XML as the app's primary UI toolkit.
- Full TalkBack semantics inside the LVGL canvas.
- Perfect vsync phase lock (a documented trade-off unless Phase 32 changes it).
- 32-bit ABIs until the NDK/CMake combination supports them.
- Multiple simultaneous live displays.
- Automating Play Console forms or the store listing.

## Success metrics

Achieved in v1.4.0:

- A release artifact proven release-signed by a gate.
- `apiCheck` green with a documented public surface.
- Every guard detector has broken, clean and wiring canaries.
- Zero known crash, use-after-free or data-race findings in shipped code
  (the ASan and data-race findings found in v1.4.1's pass are fixed, below).

Achieved in v1.4.1:

- The performance table filled from a physical-device run.
- Every `.md` in the repo agrees with the code, not with the previous release.
- A pixel pass on a high-density and a low-density physical device, not only the
  emulator.

Achieved in v1.4.2:

- One command runs the whole release gate set (`tools/verify.ps1`), including
  AddressSanitizer, and the version is written in one place.
- The published artifact proves the features it ships: the release smoke walks
  every app screen and asserts the frame callback moves.
- Layout is checked across a size/density matrix (including landscape), not on
  one reference device.
- Measured performance on two physical devices, with the device-side traps that
  make a run look broken (a silenced log buffer) documented.

Still open for v1.5.0:

- The refresh-rate observer is implemented and unit-level tested, but the
  high-refresh path has not been observed on hardware: the only panel that
  supports 90/120 Hz was not connected for the v1.4.2 run.

## Progress tracking

| Phase | Status | Notes |
|---|---|---|
| 27. Memory safety and crashes | In progress | Fixes landed; device soak pending |
| 28. Threading and lifecycle | In progress | Fixes landed; stress tests pending |
| 29. Release integrity | Complete | v1.3.1 release verified it |
| 30. Documentation truth | Complete | Consistency guard pending |
| 31. Test depth | In progress | See remaining list |
| 32. Frame pacing and performance | Complete | Frame callback, monitor bridge, warm-up frame, pacing diagnostics and the measured table (v1.4.1, re-measured v1.4.2). The high-refresh verification stays open |
| 33. Public API contracts | In progress | Remaining polish |
| 34. Accessibility completion | Not started | |
| 35. Interop and developer experience | Complete | Quickstart covers drawing/frame/bleed; the hybrid sample has an entry point; template + generator share one version (v1.4.2) |
| 36. LVGL currency | Deferred | Explicitly out of this release |

## Architecture Decision Records

ADR-001..ADR-020 are unchanged and kept below (source files reference them as
`ADR-NNN`). ADR-021 records the roadmap restructure.

### ADR-001: Use Git Submodule for LVGL Source

**Status**: Accepted

**Context**: LVGL needs to be updated independently from the Android framework.

**Decision**: Use Git submodule pinned to a specific version tag.

### ADR-002: Library Module Architecture

**Status**: Accepted

**Context**: Framework code should be reusable.

**Decision**: `lvgl-android` library module + `app` sample module.

### ADR-003: DIRECT Render Mode

**Status**: Accepted

**Context**: ANativeWindow swapchain issues with partial rendering.

**Decision**: Full-screen framebuffer with DIRECT render mode.

### ADR-004: Dedicated LVGL Thread

**Status**: Accepted

**Context**: LVGL timer handler needs regular calls without blocking UI thread.

**Decision**: A dedicated thread paced by one monotonic deadline derived from
the display refresh rate, signalled by a condition variable.

### ADR-005: R/B Pixel Swap

**Status**: Accepted

**Context**: LVGL BGRA vs Android RGBA format mismatch.

**Decision**: Per-pixel channel swap in flush callback.

### ADR-006: Core-Only Compilation

**Status**: Accepted

**Context**: Drivers/demos/examples cause symbol conflicts and bloat.

**Decision**: CMakeLists.txt compiles only core modules.

### ADR-007: Material 3 Theme Integration

**Status**: Accepted

**Context**: Users expect Material Design.

**Decision**: `MaterialTheme` with Material 3 color tokens synced to LVGL.

### ADR-008: JNI Engine Pattern

**Status**: Accepted

**Context**: Global C++ variables unsafe for multiple instances.

**Decision**: Engine struct with handle-based JNI interface.

### ADR-009: Kotlin-First API

**Status**: Accepted

**Context**: Developers write Kotlin, not C++.

**Decision**: Kotlin APIs in `com.lvgl.android` package.

### ADR-010: ADR Location

**Status**: Accepted

**Context**: Decisions need documentation.

**Decision**: Stored in ROADMAP.md.

### ADR-011: Machine-Readable Comment Schema

**Status**: Accepted

**Context**: AI agents and tools need structured comments, not prose, to read
the intent behind non-obvious code.

**Decision**: Source files carry `@tag key=value` annotations (guard-rule,
invariant, decision, breadcrumb, machine-json, contract, ai-hint, why, do-not,
trap). `MachineCommentValidationTest` parses and validates every annotation in
the repo. See `docs/agent-comment-schema.md`.

### ADR-012: Breadcrumb Trail for AI Agents

**Status**: Accepted

**Context**: Non-obvious decisions were scattered across markdown, so an agent
could not follow the trail without reading every file.

**Decision**: `docs/agent-breadcrumbs.json` is the machine-readable decision
trail. Each entry has an id, decision, rationale, consequences, files, symbols,
see-also ADRs, do-not list and an AI hint. Source files link to entries via
`@breadcrumb BC-NNN`; every entry must be referenced at least once.

### ADR-013: Mutation-Style Canary Tests

**Status**: Accepted

**Context**: A guard test once passed while checking nothing (a broken repo-root
path made `exists()` false), so green did not mean safe.

**Decision**: Guard detection lives in `GuardRules` and `GuardCanaryTest` feeds
each detector a broken fixture that must be detected (no false green) and a
clean fixture that must not be (no false positive). See `BC-014`.

### ADR-014: Material 3 Component Kit

**Status**: Accepted

**Context**: Apps should look and behave natively while staying pure LVGL, but
hand-rolled widgets drifted from Material and did not follow the theme.

**Decision**: A native component kit renders Material 3 from the tonal palette;
every component reads `ui_palette()` so a whole app re-themes by construction.
See `BC-030`.

### ADR-015: Balanced APK Size Budget

**Status**: Accepted

**Context**: The unminified universal release was 8.4 MB, which is too large for
a "small, efficient" framework.

**Decision**: Enable R8 full mode, resource shrinking, per-ABI splits, the static
C++ STL, legacy native packaging and English-only resources. Budget: 4 MB per
ABI, 6 MB universal, enforced by `tools/size-report.ps1` in CI. See `BC-031`.

### ADR-016: Developer Toolkit

**Status**: Accepted

**Context**: Starting a new app should take minutes, not a copy of the sample.

**Decision**: Ship a quickstart, a public API reference, a copyable `template/`,
a `com.lvgl.android.app` Gradle plugin, consumer ProGuard rules and a
binary-compatibility API dump. See `BC-032`.

### ADR-017: Kotlin UI Builder

**Status**: Accepted

**Context**: The public API was screen-level only - an app could pick one of
eight built-in screens but could not build its own UI, which made the framework
unsuitable for real apps.

**Decision**: Apps declare screens with the `LvglUi` Kotlin DSL. The tree is
serialised to JSON, rendered by the existing native UI kit (so there is still
one source of truth for widget styling), and interactions return as typed
events. App screen ids start at 1000. See `BC-033`.

### ADR-018: Verify the artifact that ships

**Status**: Accepted

**Context**: CI gates could pass on malformed or missing input, the manifest of
the shipped APK was not inspected for exported components, and the emulator walk
exercised only the debug APK. A release-only break - R8 shrinking JNI entry
points, a missing ABI split, an exported sample activity, or an AGP/SDK
mismatch - could therefore reach users unnoticed.

**Decision**: Make every gate fail closed on missing/malformed input, prove each
detector with canaries (including wiring canaries), align the toolchain with API
36 behind a Gradle check, inspect the release APK for unintended exported
components, and smoke-test the actual release artifact in CI before the release
workflow proceeds. See `BC-037`.

### ADR-019: Interop and escape hatches are part of the framework

**Status**: Accepted

**Context**: LVGL renders into its own `SurfaceView`. An app that needs
platform widgets, TalkBack semantics, a camera preview or Compose navigation
must be able to use them without abandoning LVGL everywhere.

**Decision**: `LvglSurfaceView` is usable as a normal view in an Activity,
Fragment or Compose `AndroidView`; native views can be composited above it with
their own overlay flags (the camera preview is the proof); and a screen can be
moved back to Compose/XML incrementally. `HybridSampleActivity` demonstrates
both directions of the bridge. Documented in `docs/interop.md` and
`docs/migration.md`.

### ADR-020: Accessibility node bridge with an explicit boundary

**Status**: Accepted

**Context**: An LVGL canvas has no Android view hierarchy, so TalkBack cannot
see its widgets. Announcements alone are not enough for exploration.

**Decision**: Expose an `AccessibilityNodeProvider` on `LvglSurfaceView` that
mirrors `LvglUi` app screens (ids >= 1000) as virtual nodes with actions pushed
back through `LvglUi.updateNode()`. Built-in screens, exact geometry and native
text/scroll semantics are explicitly out of scope; those screens use a native
view fallback. Documented in `docs/accessibility.md`.

### ADR-021: The roadmap is a plan, not a changelog

**Status**: Accepted

**Context**: ROADMAP.md grew to several hundred lines of completed phases and
duplicated CHANGELOG.md, while having no forward-looking section. Agents and
contributors had to reconstruct what was next.

**Decision**: Keep release history in CHANGELOG.md and tags. ROADMAP.md holds
the mission, principles, current priorities, planned phases with acceptance
criteria, non-goals and an ADR index/appendix. Completed phases are summarised,
not enumerated. ADR-010's location decision remains in force for the ADR
appendix.

## Change log of this roadmap

- 2026-10-16: Roadmap created.
- 2026-11-26: Phase 26 complete; v1.3.0 shipped.
- 2026-12-09: v1.3.1 shipped; revised after the full-project audit. Phases 1-26
  compressed to history, Phases 27-36 added, ADR-021 added.
- 2026-12-29: v1.4.0 shipped (drawing shapes, frame callback, full-bleed screens)
  and v1.4.1 followed (release-link and ASan fixes, the measured performance
  table, a second device class in the visual pass).
- 2026-12-30: v1.4.2 prepared: one-command verification, single-source version
  and sizes, a release dry run, a layout matrix over four size/density cases, the
  release smoke walking every app screen, 16 KB page alignment, and the
  accessibility / refresh-rate / lint clean-up. Phases 32 and 35 closed.
