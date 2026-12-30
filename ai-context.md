# AI Context — Notable Findings & Quirks

## Emulator

### Emulator Won't Start

**Problem**: After killing the emulator process, it may not restart. `adb devices` shows no devices/emulators even after `adb start-server`.

**Root Cause**: The `emulator.exe` binary is at `$env:ANDROID_HOME\emulator\emulator.exe`. There is no `emulator.exe` under `$env:ANDROID_HOME\platform-tools` (that directory only ships `adb.exe`), so the path that was being used did not exist.

**Solution**: Start the emulator binary directly:
```powershell
$env:ANDROID_HOME = "<path-to-the-android-sdk>"
$env:ANDROID_AVD_HOME = "$env:USERPROFILE\.android\avd"
Start-Process -FilePath "$env:ANDROID_HOME\emulator\emulator.exe" -ArgumentList "-avd", "test_avd", "-no-window", "-no-audio", "-gpu", "swiftshader_indirect", "-wipe-data" -WindowStyle Hidden
```

### ADB Unauthorized

**Problem**: After deleting ADB keys, the emulator shows as `unauthorized`.

**Root Cause**: The emulator's userdata partition stores the host's public key. Deleting host keys breaks authentication.

**Solution**: Wipe emulator data with `-wipe-data` flag to clear stored keys, then restart ADB server so new keys are accepted.

### ADB Output Parsing

**Problem**: `adb shell getprop sys.boot_completed` sometimes outputs nothing to stdout.

**Solution**: Use `adb shell uname -a` and `adb devices` to verify the device is responsive instead.

## Build Environment

### CMake `share/cmake-X.Y` Missing from GitHub Releases

**Problem**: GitHub release zips for CMake don't include `share/cmake-X.Y` directory.

**Symptom**: `CMake Error: Could not find CMAKE_ROOT !!!`

**Solution**: Copy `share` from a working CMake install (e.g., auto-downloaded `3.22.1-2`):
```powershell
Copy-Item "$env:ANDROID_HOME\cmake\3.22.1-2\share" "$env:ANDROID_HOME\cmake\3.22.1\" -Recurse -Force
```

### NDK r26b + x86_64 Build

**Problem**: NDK r26b with Clang 17 cannot link x86_64 binaries with CMake 3.22.1 because it does not automatically resolve `libatomic` for x86_64.

**Symptom**: `ld.lld: error: unable to find library -latomic`

**Solution**: Added `target_link_options(lvgl_android PRIVATE -latomic)` in `CMakeLists.txt`, guarded by `ANDROID_ABI STREQUAL "x86_64"`. Both `arm64-v8a` and `x86_64` now build and are packaged in the debug APK.

**Note**: armeabi-v7a still blocked (missing `libclang_rt.builtins-arm-android.a`).

### Demo Activity setContentView Conflict

**Problem**: Demo activities that extend LvglActivity called `setContentView()` with native Android views, replacing the LVGL SurfaceView and causing greyed out "system UI isn't responding" screen.

**Solution**: Activities extending LvglActivity must NOT call `setContentView()`. Use `loadDemo(id)` to switch LVGL content instead. Use `AppCompatActivity` for native Android views.

## Rendering / UI Bugs Fixed in This Session

### Demo Activities Called setContentView (ANR)

**Problem**: CameraSample / GameSample / LauncherSample extended `LvglActivity` and called `setContentView()`, replacing the LVGL SurfaceView and producing the greyed-out "System UI isn't responding" screen.

**Fix**: Removed all `setContentView()` calls; status is rendered in LVGL via `LvglEngine.instance.setStatusText()`.

### Render Thread Blocked UI Thread

**Problem**: `nativeDeinitDisplay`/`nativeDestroy` joined the LVGL thread from the UI thread; if the render thread was blocked in `ANativeWindow_lock`, the UI thread wedged → ANR.

**Fix**: Set a `stopping` flag the flush callback checks; plain join returns promptly.

### "System UI Isn't Responding" on First Frame

**Problem**: The emulator is x86_64 but the APK shipped only `arm64-v8a`, forcing slow Berberis ARM translation. Startup took ~14s and was mistaken for an ANR.

**Fix**: Added `x86_64` to `abiFilters`; native x86_64 builds now.

### JNI Nav Crash (jobject invalid)

**Problem**: `nativeSetNavCallback` JNI signature was `(env, thiz, navigator)` but Kotlin passed `(handle, navigator)` — the handle value was read as the navigator jobject → "invalid JNI transition frame reference".

**Fix**: Corrected signature to `(env, thiz, handle, navigator)`.

### g_vm Never Set

**Problem**: `nav_valid()` always returned false because `JNI_OnLoad` was removed during the port rewrite, so `g_vm` stayed null and navigation silently failed.

**Fix**: Restored `JNI_OnLoad` in `lvgl_port.cpp`.

### MotionEvent Requires Robolectric

**Problem**: Unit tests using `MotionEvent.obtain()` fail with "not mocked" error.

**Solution**: Use `androidTest` (instrumented tests) for MotionEvent-dependent code. Pure logic tests can use `test` source set without Android framework.

## Threading, Layout & Interaction (Latest Session)

These four classes of bug are the ones that actually made the UI look broken.
They are all consequences of LVGL semantics that differ from Android's.

### Decorative `lv_obj` Children Swallow Taps

**Problem**: Tapping a menu card did nothing. The `LV_EVENT_CLICKED` handler on the
card never fired.

**Root Cause**: A plain `lv_obj_create()` object is **clickable by default**
(`lv_obj.c` sets `obj->clickable = 1`). LVGL's hit test returns the topmost
*clickable* object, so the card's inner column/labels (decorative containers)
captured the press and the click never reached the card.

**Fix**: `demo_ui.cpp` routes every decorative object through `ui_decorative()`,
which clears `LV_OBJ_FLAG_CLICKABLE` and `LV_OBJ_FLAG_SCROLLABLE`. Any object
that should not itself handle input (labels, accent bars, inner columns) must go
through it, or it will steal taps from a clickable ancestor.

### Containers Have No Layout Unless You Set One

**Problem**: Card titles and subtitles were drawn on top of each other.

**Root Cause**: A plain `lv_obj` has **no layout**, so all children are placed at
(0, 0) and overlap. The old code created card/column containers without calling
`lv_obj_set_layout()`.

**Fix**: Every container that holds more than one child sets an explicit flex
layout (`ui_make_row`/`ui_make_column`).

### Fonts Are Fixed Pixel Sizes (dp → px → nearest enabled size)

**Problem**: All text rendered at roughly 5–7sp — unreadably small.

**Root Cause**: LVGL fonts are fixed *pixel* sizes. The code used
`lv_font_montserrat_14` / `_20` directly, which on a 440 dpi screen is ~5–7sp.

**Fix**: `ui_font(dp, dpi)` converts a dp request to pixels and picks the nearest
enabled Montserrat size; `ui_dpx(dp, dpi)` does the same for spacing. The enabled
ladder lives in `lv_conf.h`.

**Limit**: LVGL ships Montserrat **only up to size 48**. Requesting
`lv_font_montserrat_56/64/72` fails to compile — the ladder caps at 48 even on a
440 dpi display.

### `scheduleTask()` Under `engine->mutex` Deadlocks (ANR)

**Problem**: Switching screens froze the UI thread → "System UI isn't responding".

**Root Cause**: `nativeSetScreen` / `nativeApplyTheme` held `engine->mutex` and
then called `scheduleTask()`, which locks the *same non-recursive* mutex again.

**Fix**: Never call `scheduleTask()` while holding `engine->mutex`. Take the
lock, copy what is needed, release, then schedule.

### Activity Switches: Rebind the Surface, Don't Rebuild the Display

**Problem**: Switching activities showed the wrong screen, or wedged during
startup.

**Root Cause**: Each activity tore down and recreated the LVGL display; Android
also delivers `surfaceDestroyed` for the *old* activity after the new one is
resumed, so the stale callback could clobber the live display.

**Fix**: The engine (and its display) is process-wide and outlives every
activity. `nativeInitDisplay` takes the new `ANativeWindow`, and the render
thread installs it; when the size is unchanged it is a pure *rebind* (fast path,
no display rebuild). Display binding is owner-scoped:
`initDisplay(owner, …)` / `deinitDisplay(owner)` — `deinitDisplay` from a stale
owner is ignored because it no longer matches `activeOwner`.

### Returning to an Activity Showed the Previous Activity's Screen

**Problem**: Pressing back from a sample left that sample's screen visible on the
menu activity.

**Root Cause**: The display is shared process-wide and keeps the last screen id,
so returning to an activity that never called `setScreen` again showed the wrong
screen.

**Fix**: `LvglActivity.setLvglScreen(id)` records the id, and `onResume` re-asserts
it when the display is showing a different screen (the equality check also
covers the first resume, since `onCreate` already requested the screen).

### Live Status Text Was Wiped by the Resume Rebuild

**Problem**: The launcher screen sat on "Loading installed apps..." even though
the activity had pushed the real list.

**Root Cause**: `onResume` re-asserting the screen triggers a rebuild, which
resets the status label to the screen's initial text.

**Fix**: `nativeSetStatusText` caches the text together with the screen id it
belongs to, and `rebuild_screen()` re-applies it after a rebuild (only for the
matching screen, so text cannot leak between screens).

### Guard Test Silently Checked Nothing

**Problem**: `HardRuleGuardTest` passed, but two of its three rules never ran.

**Root Cause**: `File("../../../app/src/main/java")` resolved *outside* the
repository, so `exists()` was false and every check short-circuited.

**Fix**: Locate the repo root by walking up from the test working directory, and
assert the path exists so a broken path fails loudly instead of silently
passing.

## LVGL Integration

### LVGL 9.x Header Structure

**Problem**: LVGL 9.x moved headers from `src/` to `include/lvgl/`. Old `#include "lvgl.h"` no longer works.

**Solution**: Use `#include "lvgl/lvgl.h"` with include path pointing to `lvgl/include/`.

### LVGL Color Format

**Fact**: LVGL stores `lv_color32_t` as `{blue, green, red, alpha}` (BGRA). Android `RGBA_8888` expects `{red, green, blue, alpha}`. R/B swap required during framebuffer copy.

### LVGL User Data APIs

**Fact**: `lv_display_set_user_data()`, `lv_display_get_user_data()`, `lv_indev_set_user_data()`, `lv_indev_get_user_data()` available in LVGL 9.6.x.

### LV_THEME_DEFAULT_LIGHT Not Defined

**Problem**: LVGL 9.6.x doesn't define `LV_THEME_DEFAULT_LIGHT`.

**Solution**: Use `0` for light mode, `LV_THEME_DEFAULT_DARK` for dark mode.

### `LV_COLOR_DEPTH` Deprecated in LVGL 9.6

**Problem**: Defining `LV_COLOR_DEPTH` logs `#warning LV_COLOR_DEPTH is deprecated
and will be removed in a future release. Define LV_COLOR_FORMAT_DEFAULT instead`.

**Root Cause**: LVGL 9.6 replaced the depth macro with a colour-format token and
derives the depth from it (`include/lvgl/config/lv_conf_internal.h`). It is still
accepted, so the build succeeds — only the warning is new.

**Solution**: Define the format instead. `LV_COLOR_FORMAT_XRGB8888` is
byte-identical to the old depth-32 layout (`{B,G,R,X}` in memory on
little-endian), so the flush callback's R/B swap and the Kotlin `RGBA_8888`
window format are unchanged. Never set both: defining the format suppresses the
legacy macro.

### Deprecated `lv_obj_*_flag` APIs in LVGL 9.6

**Problem**: `lv_obj_add_flag`, `lv_obj_remove_flag`, `lv_obj_set_flag`,
`lv_obj_has_flag` and `lv_obj_has_flag_any` all emit
`-Wdeprecated-declarations` in LVGL 9.6.

**Root Cause**: LVGL 9.6 replaced the generic flag API with dedicated per-flag
setters and predicates (`lv_obj_set_hidden`, `lv_obj_set_clickable`,
`lv_obj_is_clickable`, …).

**Solution**: Prefer the dedicated APIs in new code where a setter exists.
`lvgl-android` keeps the generic calls (several used flags have no dedicated
setter, e.g. `LV_OBJ_FLAG_FLOATING` and `LV_OBJ_FLAG_USER_1`) and silences the
warning with a file-local `#pragma GCC diagnostic ignored
"-Wdeprecated-declarations"`; `native-tests/test_main.cpp` uses the dedicated
`lv_obj_is_clickable` so it builds warning-free.

## Kotlin/JNI

### JNI Function Naming

**Rule**: JNI functions must follow `Java_<package>_<Class>_<method>` with underscores replacing dots. Package `com.lvgl.android.engine` with class `LvglEngine` becomes `Java_com_lvgl_android_engine_LvglEngine_*`.

### Kotlin Property vs JNI Method Conflict

**Problem**: Kotlin `var isImmersive` generates getter `isImmersive()` conflicting with `InputMethodService.isImmersive()`.

**Solution**: Use a different property name like `immersiveMode`.

## Git Submodule

### LVGL Version Update

```powershell
cd lvgl
git fetch --tags
git checkout vX.Y.Z
cd .. && git add lvgl && git commit -m "Update LVGL to vX.Y.Z"
```

## Release, CI and Native Traps (v1.4.x)

### `dispatch_frame` Must Live Inside `namespace lvgl_android`

**Problem**: The release link failed with `undefined symbol: lvgl_android::dispatch_frame(float)` while the debug build linked fine.

**Root cause**: the forward declaration at the top of `lvgl_port.cpp` is inside `namespace lvgl_android`, but the definition sat at global scope after the `extern "C"` block. Debug links went through a different symbol table path and hid it.

**Resolution**: define the function inside `namespace lvgl_android` (next to `ui_emit_event`), matching the declaration. A release-only link failure is always a namespace/visibility mismatch, never a CMake glob problem.

### R8 Renames a Method That Only Native Calls

**Problem**: The frame callback worked in debug but never ticked in a release build; `GetMethodID` returned null.

**Root cause**: the bridge was a Kotlin lambda. R8 renamed its implementation method (`onFrame` -> `a`) because nothing in Java called it. Keeping the *interface* in `consumer-rules.pro` is not enough - the implementing method also has to be kept.

**Resolution**: use a named class (`LvglEngine.FrameBridge`) and keep the implements rule as well. `JniMethodNameGuardTest` fails when a `GetMethodID` name is not covered by both an interface keep rule and an implements rule, so this cannot regress silently.

### A `const char*` JSON String Must Not Be Bound to a `const std::string&`

**Problem**: AddressSanitizer reported `stack-use-after-scope` in `skipWs()` on every `ui_update_node()` call - including in the shipping release build, where it read stale stack.

**Root cause**: `JsonParser` stored `const std::string& s`, and `ui_update_node` passed a `const char*`; the compiler materialised a temporary `std::string` for the constructor call, and it died at the end of that full expression.

**Resolution**: `JsonParser` has a `const char*` overload that owns a copy, and the rvalue overload is `= delete` so a temporary can never be bound again. Rule: any parser/builder that stores a string reference must have an owning overload for C strings.

### A Device Can Silence Every App Log (`persist.log.tag=S`)

**Problem**: `logcat` returns nothing for the app on a 640x960@240dpi phone: the harness reported "LVGL did not initialise" and the performance monitor produced an empty log, while the app was running and rendering correctly.

**Root cause**: the device ships `persist.log.tag=S`, which suppresses log output at the source. `logcat -b all` still shows old `events`, so the buffer looks alive but empty.

**Resolution**: per-tag properties override it and persist nothing: `adb shell setprop log.tag.LvglPerfMon I` (same for `LVGLLayout`, `LVGLPort`, `LVGLShow`). `tools/dynamic-test.ps1` and the measurement recipe set the tags they assert on; without that, a healthy build looks broken and an empty performance log looks like a measurement of zero.

### Emulator `INSTRUMENTATION_ABORTED: System has crashed` Is a Device Fault

**Problem**: the instrumented tests reported "Starting 0 tests" and aborted; waiting for `sys.boot_completed` did not recover it, four attempts in a row failed. A later run failed differently: `Device emulator-5554 API level=1. Cannot install split APKs`.

**Root cause**: on the no-KVM software-emulated API 36 image the system server can wedge *after* `boot_completed=1` and after `cmd package` still answers. Waiting does not fix a wedged system server.

**Resolution**: `tools/ci-dynamic.sh` treats `INSTRUMENTATION_ABORTED`, `System has crashed`, `Starting 0 tests` and `ShellCommandUnresponsiveException` as unhealthy-device markers, probes readiness cheaply (device state, `boot_completed`, a numeric API level, zygote running, a responsive shell) and recovers with a bounded `adb reboot`. Never retry a failure on a healthy device: a real app failure must stay red.

**And the durable part**: the tests are no longer run through Gradle's `connectedDebugAndroidTest`. AGP installs them with ddmlib's `SplitApkInstaller`, which refuses to run when its cached device API level is 1 - exactly what happens when ddmlib's property fetch times out on a slow TCG image (the shell still answers 36). `tools/ci-dynamic.sh` now builds `assembleDebugAndroidTest` and runs `adb install -r -t` + `adb shell am instrument -w com.lvgl.android.test/androidx.test.runner.AndroidJUnitRunner`, checking for `OK (`. adb has no API-level gate and the real failure is printed.

**Also**: do not launch a system activity to "settle" the device before Gradle; that keeps the CPU busy precisely while ddmlib fetches the device properties.

## Emulator Commands Quick Reference

### Start Emulator
```powershell
$env:ANDROID_HOME = "<path-to-the-android-sdk>"
$env:ANDROID_AVD_HOME = "$env:USERPROFILE\.android\avd"
Start-Process -FilePath "$env:ANDROID_HOME\emulator\emulator.exe" -ArgumentList "-avd", "test_avd", "-no-window", "-no-audio", "-gpu", "swiftshader_indirect", "-wipe-data" -WindowStyle Hidden
```

### Wait for Boot
```powershell
$env:ANDROID_HOME = "<path-to-the-android-sdk>"
& "$env:ANDROID_HOME\platform-tools\adb.exe" devices
# Wait until "1" is returned for sys.boot_completed
& "$env:ANDROID_HOME\platform-tools\adb.exe" shell "getprop sys.boot_completed"
```

### Install & Run App
```powershell
$env:ANDROID_HOME = "<path-to-the-android-sdk>"
& "$env:ANDROID_HOME\platform-tools\adb.exe" install -r "<repo>\app\build\outputs\apk\debug\app-universal-debug.apk"
& "$env:ANDROID_HOME\platform-tools\adb.exe" shell am start -n com.lvgl.sample/.MainActivity
```

### Capture Screenshot
```powershell
$env:ANDROID_HOME = "<path-to-the-android-sdk>"
& "$env:ANDROID_HOME\platform-tools\adb.exe" shell screencap -p /sdcard/screenshot.png
& "$env:ANDROID_HOME\platform-tools\adb.exe" pull /sdcard/screenshot.png "<repo>\screenshots\screenshot.png"
```

## Guard Tests & Machine-Readable Comments (2026-10-31)

### A Green Guard Test Can Still Check Nothing

**Problem**: `HardRuleGuardTest` passed while two of its three rules never ran,
because a hardcoded relative path resolved outside the repository and
`File.exists()` was false.

**Root Cause**: The suite short-circuited on a missing path instead of failing.

**Fix**: Locate the repo root by walking up from the working directory and
assert the path exists. Detection logic moved to `GuardRules` so
`GuardCanaryTest` can feed each detector a broken fixture that must be detected
(false-green protection) and a clean fixture that must not be (false-positive
protection). Annotation validation moved to `AnnotationValidator`, which has its
own canaries for dangling/orphaned references and unknown tags/rules. Verified by
injecting a dangling `@breadcrumb BC-999` and a real `setContentView()` call:
both were caught with file:line.

### Annotation Parser Edge Cases

**Facts**:
- `MiniJson` must distinguish a valid JSON `null` from a parse failure; use a
  sentinel, not `value() ?: return null`.
- `MiniJson.Parser.str()` must check `atEnd()` before `s[i]`, or `"{"` throws
  `StringIndexOutOfBoundsException` instead of returning null.
- The comment scanner skips string/char literals so `@breadcrumb` inside a
  string is not parsed as an annotation.

### Machine-Readable Comment Schema

- Schema: `docs/agent-comment-schema.md`; trail: `docs/agent-breadcrumbs.json`.
- `MachineCommentValidationTest` fails the build on an unknown tag, a dangling
  `BC-`/`ADR-` reference, invalid `@machine-json`, or an orphaned breadcrumb.
- Every `BC-NNN` entry must be referenced by at least one in-code annotation.

### demo_ui.h / demo_ui.cpp / demo_showcase.cpp Link Drift

**Problem**: `assembleDebug` failed with `ld.lld: error: undefined symbol:
lvgl_android::ui_dpi()` (and `ui_dpx`, `ui_make_panel`, `ui_decorative`,
`ui_make_column`, `ui_make_label`).

**Root Cause**: `demo_ui.h` declared the public `ui_*` UI-kit API and the new
`demo_showcase.cpp` consumed it, but `demo_ui.cpp` still defined the old static
names (`dpx`, `make_panel`, `make_column`, `make_label`, `decorative`). The
declared functions had no definition, so the linker failed.

**Fix**: Renamed the helpers in `demo_ui.cpp` to the `ui_*` names and dropped
`static` so they have external linkage; added `int ui_dpi()`. Removed the legacy
`dpx` declaration and the duplicate `ui_font` declaration from `demo_ui.h`.
Both arm64-v8a and x86_64 now link. See `BC-017`.

## Full Debug Pass (2026-10-31)

### Showcase Frame Callback Was Cleared at Thread Start

**Problem**: Tapping a showcase tile created a `Window` and called `open()`, but
the window never appeared (state stayed `Opening`, opacity stayed 0).

**Root Cause**: `lvgl_thread_func` calls `lvgl_anim::Engine::instance().reset()`
at thread start, and `reset()` cleared `frame_callback_`. The showcase sets its
callback while the screen is built — which happens *before* the render thread
starts — so the callback was wiped immediately.

**Fix**: `Engine::reset()` no longer clears `frame_callback_`; the showcase owns
its callback and clears it via `ui_reset_showcase()` when the screen is left.
See `BC-018`.

### Window Backdrop Participated in the Screen's Flex Layout

**Problem**: Opening a window made the launcher tiles vanish.

**Root Cause**: The window's 2000x2000 backdrop was a child of the screen, which
has a flex column layout. It consumed the column and pushed the tiles off-screen.

**Fix**: `LV_OBJ_FLAG_FLOATING` on both the backdrop and the container so they
ignore the parent's layout. The container also needs it so `lv_obj_set_pos()`
honours the animated x/y.

### Menu Showed Only Six Cards

**Problem**: The seventh menu card (`Showcase`) was unreachable from the UI.

**Root Cause**: `build_menu_screen` looped `for (int i = 0; i < 6; i++)` while
`items[]`/`ids[]` had 7 entries.

**Fix**: loop over the whole `kDemos` array (`i < 8`: the seven samples plus App Demo).

### `lv_indev_t` Leaked on Every Display Rebuild

**Problem**: `shutdown_display()` deleted the display but never the input device;
`init_display()` created a new one each time.

**Fix**: `lv_indev_delete(engine->indev)` + null in `shutdown_display()`.

### `LvglActivity` Used an API-30-Only Insets API

**Problem**: `android.view.WindowInsets.Type.systemBars()` crashes on API 24-29
(minSdk is 24).

**Fix**: `androidx.core.view.WindowInsetsCompat.Type.systemBars()`.

### Launcher Showed Almost No Apps

**Problem**: `getInstalledApplications()` returned a near-empty list on API 30+.

**Root Cause**: No `<queries>` declaration, so package visibility filtering hid
most packages.

**Fix**: Added `<queries><intent><action android:name="android.intent.action.MAIN"/>`
to `app/src/main/AndroidManifest.xml`. The launcher now lists 131 apps.

## M5Tab5 Dashboard Session (2026-11-03)

These were discovered while replacing the list menu with an M5Tab5-style device
dashboard (a full-screen Android schematic plus floating control panels).

### `lv_line_set_points()` Keeps the Point Pointer

**Problem**: Bus lines in the schematic were invisible.

**Root Cause**: `lv_line_set_points()` stores the caller's `lv_point_precise_t`
array instead of copying it. Passing a stack array left a dangling pointer, so
the widget drew garbage and self-sized to nothing.

**Fix**: Static per-bus point storage (`s_bus_points`) that outlives the lines.

**Note**: The line's self-size is `max(points.x), max(points.y)`, not a bounding
box; position the line at (0,0) and use parent coordinates.

### Short Taps Are Dropped Between LVGL Polls

**Problem**: `adb shell input tap` produced no click on some screens; a 200 ms
press always worked.

**Root Cause**: LVGL polls the input device once per rendered frame. With
software GL the emulator renders at ~3 fps, so a 2 ms DOWN/UP pair can land
entirely between two polls and was seen only as RELEASED.

**Fix**: `touch_read_cb` holds PRESSED until LVGL has polled the press once
(`touchPressSeen`, cleared on ACTION_DOWN). See BC-024.

**Note**: `adb shell input tap` emits DOWN and UP ~2 ms apart — always use a
slow `input swipe X Y X Y 200` when testing taps by hand.

### Navigator Lost After Returning From a Child Activity

**Problem**: After BACK from a sample, dashboard taps did nothing
(`drainNav id=N valid=0`).

**Root Cause**: A destroyed child activity sets the engine's navigator to null.
`onCreate` only re-registered it, and the parent's `onResume` runs *before* the
child's `onDestroy`, so an unconditional clear wiped the restored bridge.

**Fix**: `LvglActivity` stores its navigator in a field, re-registers it in
`onResume` when it differs, and clears it in `onDestroy` only if it is still
this activity's. See BC-025.

### Window Brightness Must Be Posted to the UI Thread

**Problem**: The LCD panel updated but the screen never dimmed.

**Root Cause**: Native calls `setBrightness` on the LVGL thread;
`WindowManager.LayoutParams.screenBrightness` triggers `View.requestLayout()`,
which throws `CalledFromWrongThreadException` (silently cleared by JNI).

**Fix**: `window.decorView.post { ... }` in the `ScreenNavigator.setBrightness`
implementation of `LvglActivity` (it calls `LvglSystemControl.applyBrightness`).

**Note**: The emulator ignores brightness, so verify via logcat
(`LvglSystemControl: applyBrightness=...`), not screenshots.

### Clock Timer / Status Labels Must Be Torn Down on Every Screen Switch

**Problem**: After visiting the showcase, LVGL logged
`lv_obj_get_display: No screen found` repeatedly.

**Root Cause**: The showcase bypasses `make_screen()`, so the dashboard's clock
timer and RTC labels survived `lv_obj_clean()` and the timer kept touching freed
labels.

**Fix**: `launch_screen()` deletes `g_clock_timer` and clears every status-bar
label pointer before invoking the builder. It is the single entry point for all
screens. See BC-022.

### Emulator Renders at ~3 fps With SwiftShader

**Fact**: A 1080x2340 DIRECT-mode framebuffer with a per-pixel R/B swap is
expensive under `swiftshader_indirect`; frame times of 200-500 ms are normal.

**Consequences**:
- Animations and spring physics run slowly but remain frame-rate independent.
- Input polling is coarse; see the short-tap fix above.
- Do not mistake slow frames for an ANR.

## Beautiful-by-Default Session (2026-11-04)

### Empty `LV_SIZE_CONTENT` Containers in a Flex Row Become 480x480

**Problem**: The status-bar zones were reported as 480x480 squares by the layout
lint, and spacers stretched to 480 px tall.

**Root Cause**: A plain `lv_obj` with no content and `LV_SIZE_CONTENT` in a flex
row resolves its cross size to a 480 px default (`LV_DPI_DEF`) instead of 0.

**Fix**: Give such objects an explicit height (spacers use 1 px).

**Note**: Widgets (`lv_label`, `lv_button`, ...) compute their own self size and
are unaffected. Only empty plain containers are.

### Layout Lint Must Run After the First Refresh

**Problem**: `ui_layout_check()` reported garbage rectangles when called
immediately after building a screen.

**Root Cause**: LVGL computes object coordinates during the refresh; before the
first refresh `coords` is uninitialised.

**Fix**: `launch_screen` schedules a one-shot 500 ms timer that runs
`ui_layout_report()` after the first frame. Rectangles that fail a sanity check
are ignored.

### Layout Lint

- Tag: `LVGLLayout` (WARN) in every build (there is no debug-only guard).
- Report: `LvglEngine.instance.dumpLayoutReport()` returns JSON
  (`{"issues":[{"type":"overlap|bounds|text",...}]}`).
- Detection: `ui_layout_check()` walks the tree and reports overlapping
  siblings (only for flex-laid parents), children outside their parent, and
  labels whose text overflows in `LV_LABEL_LONG_MODE_CLIP`.
- Overlays (`LV_OBJ_FLAG_FLOATING` / `IGNORE_LAYOUT`) are ignored by design.
- CI: `tools/dynamic-test.ps1` fails when any `LVGLLayout` warning appears.
- Validation logic lives in `LayoutLintRules` with canaries in
  `LayoutLintGuardTest` (BC-027).

## Device-Aware Dashboard Session (2026-11-04)

### Window Backdrop Opacity Was Overridden Per Frame

**Problem**: The showcase window's scrim stayed translucent; the launcher tiles
showed through around the window.

**Root Cause**: `Window::apply_anim_values()` set the backdrop opacity to
`window_opa * 0.4f` every frame, overriding the style.

**Fix**: The scrim now uses the window's own opacity (`LV_OPA_COVER`), so it is
fully opaque once the window is open.

### Flex Column Spread Two Labels to the Chip Edges

**Problem**: Chip name/sub-labels were pushed to the top and bottom edges of
their chip and clipped by 1-2 px.

**Root Cause**: A flex column distributes its children across the track; with
two content-sized labels the gap between them grew to fill the chip.

**Fix**: Map chips no longer use a flex column. The two labels are positioned
explicitly and centred as a block (`draw_map_chip()`).

### Device Info Reaches Native Through the Engine

**Facts**:
- `LvglDeviceInfo.collect(context)` reads `Build`, `ActivityManager.MemoryInfo`,
  `StatFs`, `DisplayMetrics`, `CameraManager` and `SensorManager`.
- `LvglActivity.refreshDeviceInfo()` runs in `onCreate` before the dashboard is
  requested.
- `nativeSetDeviceInfo` copies the JNI strings into engine-owned storage (plain
  string copy, no LVGL objects, so it is safe from the UI thread).
- `rebuild_screen()` copies the engine strings onto the LVGL thread and calls
  `ui_set_device_info()` before building, so the first build already has them.
- `socMarketingName()` maps platform ids to marketing names; unknown ids fall
  back to a title-cased raw value, and `ranchu`/`goldfish` map to "Virtual SoC".

## Material Kit, Size and Toolkit Session (2026-11-04)

### Fixed-width Status-Bar Labels Can Overflow the Screen

**Problem**: The layout lint reported `child outside parent` for the battery
labels; the right edge of the status bar was clipped.

**Root Cause**: The status bar is a flex row of fixed-width labels. When the sum
of the fixed widths, `pad_column` gaps and `pad_left/right` exceeds the screen
width, the growing spacers collapse to zero and the last children overflow.

**Fix**: Keep the total fixed width under the screen width — the title is 80 dp
with an explicit height, `pad_column` is `g_tx.sm` (8 dp), and the date/clock
labels are sized to a sample string.

**Note**: The status bar is 52 dp tall; the title label needs an explicit height
(see below).

### `LV_LABEL_LONG_MODE_DOTS` Wraps Unless the Label Has a Fixed Height

**Problem**: The device-model title wrapped to two lines instead of truncating
with dots.

**Root Cause**: DOTS mode wraps the text into the label's height and only adds
dots to the last line. With `LV_SIZE_CONTENT` height the label grows to fit two
lines, so nothing is truncated.

**Fix**: Set an explicit single-line height (e.g. `ui_dpx(24, dpi)`) on labels
that must truncate with dots. `ui_fit_label()` is the alternative for shrinking
text instead.

### Library `isMinifyEnabled = true` Breaks `lintVitalRelease`

**Problem**: `assembleRelease` failed with `MainActivity must extend
android.app.Activity [Instantiatable]` for every activity, although the classes
were kept by the consumer ProGuard rules.

**Root Cause**: With the **library** module's `isMinifyEnabled = true`, lint's
release-vital class model cannot resolve the activity superclass that lives in
the library. `lintDebug` passes; only `lintVitalRelease` fails.

**Fix**: Keep `isMinifyEnabled = false` on the library module. Libraries are not
minified in place — the consumer app's R8 pass tree-shakes the whole graph. See
BC-031.

### Static C++ STL Removes `libc++_shared.so`

**Fact**: `ANDROID_STL=c++_static` links the STL into `liblvgl_android.so`, so the
per-ABI APK no longer ships a separate `libc++_shared.so` (~1.3 MB). The main
`.so` grows slightly, but the APK shrinks overall.

**Note**: The app has no other native code, so there is no STL symbol conflict.

### `useLegacyPackaging = true` Trades Install Size for APK Size

**Fact**: Compressing the native libraries inside the APK (`useLegacyPackaging =
true`) reduces the download size (the APK is zipped) at the cost of a larger
installed footprint, because Android extracts the libraries on install.

### Build Artifacts Were Tracked in Git

**Problem**: `app/build/`, `lvgl-android/build/`, `.gradle/` and `.cxx/` were
committed, inflating the repository and producing noisy diffs.

**Fix**: `.gitignore` now covers them and `git rm -r --cached` removed them from
the index. The files remain on disk.

### The Template Uses a Composite Build

**Fact**: `template/` is a standalone Gradle project that `includeBuild`s the
framework repository root and substitutes
`com.lvgl.android:lvgl-android` with `:lvgl-android`. The library module declares
`group = "com.lvgl.android"` and `version` from `gradle.properties`, so the
substitution resolves. Copy the Gradle wrapper from the framework repo into a
copied template.

## Kotlin UI Builder Session (2026-11-04)

### App Screen Ids Must Be >= 1000

**Problem**: `LvglUi.registerScreen(1000, ...)` followed by `setLvglScreen(1000)` showed the dashboard instead of the app screen.

**Root Cause**: `nativeSetScreen` rejected any id outside `0..7` (`if (screenId < 0 || screenId >= SCREEN_COUNT) return;`).

**Fix**: accept ids `>= APP_SCREEN_BASE` (1000); `launch_screen` dispatches those to `ui_build_app_screen`. See BC-033.

### Node Callbacks Do Not Cross JNI

**Problem**: `LvglUi.listener` was set, but the `onClick`/`onChange` lambdas in the DSL never fired.

**Root Cause**: only the serialised tree crosses JNI; the Kotlin lambdas stay in Kotlin. The native side reports a node id and an event type, and `LvglUi` must dispatch that to the callback captured at registration time.

**Fix**: `registerScreen` builds a `nodeId -> handler` map from the assigned tree; `receiver` invokes it before the screen-level listener.

### The Receiver Must Be Installed Independently of the Listener

**Problem**: no events arrived when an app used only node callbacks and never set `LvglUi.listener`.

**Root Cause**: the native listener was only installed when `listener` was set.

**Fix**: `registerScreen` always sets `LvglEngine.instance.uiEventListener = receiver`.

### LVGL Returns the Deepest Object Whose Hit Test Passes

**Fact**: `lv_indev_search_obj` walks children back-to-front and returns the deepest object for which `lv_obj_hit_test()` succeeds. A non-clickable `lv_obj` fails that test, so decorative children do not receive the press (this is why `ui_decorative()` works). For a "tap anywhere" surface, attach the handler to an object that actually receives the press (a button, or an explicitly clickable container).

### The Game Target Is a Button

**Decision**: the tap-the-target demo uses a `lv_button` as the target so LVGL's normal click path applies. A plain `lv_obj` child of a non-clickable container did not receive `LV_EVENT_PRESSED` reliably.

### Screenshot Coordinates Are Not Input Coordinates

**Trap**: screenshots rendered in the review pane are scaled, so coordinates read from them miss the target. Use `adb shell input tap` with the physical resolution (`adb shell wm size`) and verify with a log of the indev point.

## Showcase Window & Launcher Session (2026-11-04)

### Window Content Was Vertically Centred

**Problem**: the showcase windows showed a large empty gap between the header title and the content, and tall content could overflow the window.

**Root Cause**: `Window::create` set the content's main-axis alignment to `LV_FLEX_ALIGN_CENTER`.

**Fix**: top-align the content (`LV_FLEX_ALIGN_START`) and add a consistent 12 dp `pad_row`.

### Gauge Columns Overlapped

**Problem**: the layout lint reported overlapping siblings in the System window; the two gauge columns were wider than half the window.

**Root Cause**: the columns were content-sized and inherited theme padding, so two 174 dp columns exceeded the window width.

**Fix**: `lv_obj_set_flex_grow(col, 1)` + `pad_all(0)` and a 132 dp arc.

### Sensor Names Sat on the Bars

**Problem**: the Sensors window drew the sensor names on top of the progress bars.

**Root Cause**: the bar had a fixed 260 dp width; together with the name it exceeded the row width, so the flex layout overlapped them.

**Fix**: the bar grows to fill the row (`flex_grow(1)`) and the name takes its natural width.

### The Launcher Grid Cell Size Was Unreliable

**Problem**: `ui_make_grid` produced cells larger than the requested size and the layout lint reported children outside the parent.

**Fix**: the launcher uses a plain column of full-width rows, which is robust at any density and width.

### Arc Gauges Must Not Be Clipped

**Problem**: the showcase gauges were cropped at the top and sides.

**Root Cause**: an arc's stroke is centred on its radius (`min(w,h)/2`), so it extends past the widget bounds; in the old layout the column also had theme padding that made the arc larger than its container.

**Fix**: the gauge columns use `flex_grow(1)` with `pad_all(0)`, the arcs are 132 dp, and the columns set `LV_OBJ_FLAG_OVERFLOW_VISIBLE` so the stroke is never clipped.

### Google Play Compliance (2026-11-04)

**Requirements enforced by `PlayComplianceGuardTest`** (see `docs/play-store.md`):

- `targetSdk >= 36` (the Play requirement from 31 August 2026).
- `arm64-v8a` is present (64-bit requirement).
- The manifest declares `dataExtractionRules`, `fullBackupContent`,
  `enableOnBackInvokedCallback`, `resizeableActivity` and `localeConfig`.
- Only the optional `CAMERA` permission is requested.
- `PRIVACY.md`, `docs/play-store.md`, `backup_rules.xml`,
  `data_extraction_rules.xml`, `locales_config.xml` and the licence screen exist.

**Trap**: adding a permission makes `PlayComplianceGuardTest` fail — Play
requires a policy justification for every permission.

## CI Emulator Session (2026-11-05)

### The CI Emulator Has No Hardware Acceleration

**Fact**: GitHub's `ubuntu-latest` runners do not expose `/dev/kvm`. The
`android-emulator-runner` logs:

```
You're running a Linux VM where hardware acceleration is not available.
...
disable Linux hardware acceleration: true
```

The guest is pure software emulation: `connectedDebugAndroidTest` takes about
9 minutes for 5 tests and the whole `dynamic` job about 25 minutes.

**Consequence**: system processes are starved and crash. The Bluetooth stack
(`droid.bluetooth`) logs `AdapterState: Start Timeout Delay: 4000` and then
`Fatal signal 6 (SIGABRT)`. This is environmental noise, not an app defect.

### "Crash/ANR detected in logcat" Was a False Positive

**Problem**: `tools/dynamic-test.ps1` failed the CI walk with
`Crash/ANR detected in logcat`, although the same walk passed locally and the
app had not crashed.

**Root Cause**: the pattern `FATAL|SIGSEGV|JNI DETECTED ERROR|start timeout|ANR in com\.lvgl`
is case-insensitive and matched the Bluetooth stack's
`Start Timeout Delay: 4000` and its `Fatal signal 6 (SIGABRT)` in
`pid 3585 (droid.bluetooth)`.

**Fix**: match only lines that name the sample app — `ANR in com.lvgl.sample`,
a native tombstone (`>>> com.lvgl.sample <<<`), a Java crash
(`Process: com.lvgl.sample, PID:`) or `pid NNN (com.lvgl.sample)`.
`DynamicHarnessGuardTest` and `GuardRules.detectUnscopedCrashPattern` keep the
pattern honest. See BC-036.

**Trap**: never widen the pattern to bare `FATAL`, `SIGSEGV` or
`start timeout` — they match system-process noise on an unaccelerated emulator.

### `$isWindows` Collides With PowerShell 7's Read-Only `$IsWindows`

**Problem**: the dynamic harness passed locally on Windows PowerShell 5.1 but
failed on CI's `pwsh` with `Cannot overwrite variable IsWindows because it is
read-only or constant.` at the top of the script.

**Root Cause**: PowerShell variables are case-insensitive. Even though the
source assigned `$isWindows`, that is the same variable as the automatic,
read-only `$IsWindows` on PowerShell 7.

**Fix**: derive a distinctly named variable, e.g. `$runningOnWindows`, and use
it for the adb/aapt/gradlew executable names.

**Trap**: a green local Windows PowerShell run does not prove `pwsh` compatibility.

### Do Not Restart the Runner-Owned Emulator From the Script

**Problem**: a CI run hit the job's 6-hour limit after the dynamic harness
killed the emulator and tried to start its own. `adb wait-for-device` blocked
indefinitely because the runner owned the original process and port.

**Root Cause**: `android-emulator-runner` starts and tears down the emulator;
a `script` file must not take ownership of it. Killing it mid-walk leaves adb
waiting for a device that will never appear.

**Fix**: bounded recovery only — poll `device_ready` for at most 3 minutes and
fail fast with a clear "re-run the workflow" message. Never call `adb emu kill`
or launch a second emulator from `tools/ci-dynamic.sh`.

**Trap**: a retry loop with unbounded waits converts an emulator flake into a
6-hour job timeout; always bound each wait.

### The Runner's Emulator Refuses `-accel off` Without a TCG Opt-In

**Problem**: on `ubuntu-latest` the Release smoke and the dynamic job timed out
waiting for boot. `adb` never saw `emulator-5554`; the log showed
`Software CPU emulation (-accel off) is not supported. A hardware CPU
accelerator is required (or set ANDROID_I_WANT_MY_TCG=yes to force TCG software
emulation).`

**Root Cause**: recent emulator binaries (37.x) no longer silently fall back to
TCG. `android-emulator-runner` passes `-accel off` when `/dev/kvm` is missing, so
the emulator exits immediately and the runner polls `getprop sys.boot_completed`
until the default 600 s timeout.

**Fix**: set `ANDROID_I_WANT_MY_TCG: "yes"` in every job that uses
`android-emulator-runner`, and raise `emulator-boot-timeout` to 1500 s for the
unaccelerated API 36 image. Neither a longer timeout alone nor a fallback API
34 job can fix a device that never starts.

**Trap**: do not "fix" this by removing the smoke or marking it
`continue-on-error` — that would publish an untested artifact.

### android-emulator-runner Executes the Script Line by Line

**Fact**: the `reactivecircus/android-emulator-runner` `script` input is run one
line at a time, each as a separate `sh -c` — the log shows
`[command]/usr/bin/sh -c <line>` for every line. Multi-line constructs (shell
functions, `for`/`while` loops, `if` blocks) are split apart and fail with
`Syntax error: end of file unexpected (expecting "}")`.

**Fix**: keep the workflow `script` to a single line and put any multi-line
logic in a script file — see `tools/ci-dynamic.sh`, called as
`script: sh tools/ci-dynamic.sh`.

### The Emulator Sometimes Comes Up Offline

**Problem**: occasionally the `dynamic` job fails straight away with
`ERROR | Unable to connect to adb daemon on port: 5037` followed by
`adb: device offline` for the rest of the run; `connectedDebugAndroidTest` then
fails with "There were failing tests".

**Root Cause**: the runner has no KVM (`ProbeKVM: This user doesn't have
permissions to use KVM (/dev/kvm)`), so x86_64 emulation is software-only and
the emulator sometimes never reaches the host adb daemon.

**Fix**: the CI `dynamic` script does not restart the runner's emulator. On an unhealthy channel it waits up to 3 minutes for recovery, retries the sequence up to three times, and otherwise fails fast with a "re-run the workflow" message. A failure on a *healthy* device is never retried — that is a real test failure.

**Trap**: do not "fix" this by ignoring `connectedDebugAndroidTest` failures; a device that is offline is not a test result.

### Screenshot Coordinates Must Come From the Device, Not the Preview

**Fact**: the review pane scales screenshots, so a coordinate read off a
screenshot misses the target. Probe by pixel analysis instead — find the rows
containing the widget's fill colour, then tap the device coordinate
(`adb shell wm size`).

**Note**: `input swipe X Y X Y 250` is enough for LVGL (the touch callback holds
PRESSED until polled), but use 400 ms to be safe.

## Gate Integrity & Release Verification (2026-11-24)

A false-green audit found gates that passed when their input was missing or
malformed, and a release path CI never exercised. Each fix makes the gate fail
closed and proves the detector is actually invoked. See BC-037.

### A Malformed Layout Report Parsed as "No Issues"

**Problem**: `LayoutLintRules.parseIssues()` returned an empty list for a
malformed or non-JSON report, so `LayoutLintGuardTest` reported a clean screen.

**Root Cause**: `MiniJson.parse(json) as? Map<*, *> ?: return emptyList()` and
`root["issues"] as? List<*> ?: return emptyList()` treated a parse failure exactly
like a report with zero issues. Individual bad entries were also dropped by
`mapNotNull`, so a corrupted report looked like a perfect one.

**Fix**: fail closed — a report that cannot be parsed, or that has no `issues`
array, is a violation, and malformed entries are reported rather than skipped.
Canaries feed a broken fixture that must be detected and a clean one that must not.

**Trap**: never encode "no problems" and "could not check" as the same empty list;
that is how a lint regression becomes a green build.

### `?: return` Inside a `@Test` Turned a Parse Failure Into a Pass

**Problem**: `MachineCommentValidationTest` could report success after its JSON
parse returned null.

**Root Cause**: a `?: return` inside a `@Test` method returns normally from the
test, so a null parse was indistinguishable from a passing assertion.

**Fix**: assert the parse result (non-null and of the expected shape) instead of
returning, and cover the parser with canary fixtures. Recall the earlier MiniJson
note: a valid JSON `null` needs a sentinel distinct from a parse failure.

**Trap**: `return` inside a test is almost always a false green — use
`assertNotNull`/`assert*` or `error()` so the failure is loud.

### PlayComplianceGuardTest Checked Presence, Not Values, and Had No Canary

**Problem**: the Play gate could pass while a manifest attribute had the wrong
value, and nothing proved the detector actually ran.

**Root Cause**: checks were text-presence checks (`contains(...)`) inside the
test, with no pure detector in `GuardRules` and no `GuardCanaryTest` fixture.

**Fix**: extract a pure detector, parse and compare attribute *values* (targetSdk,
backup/locale/back-callback attributes, the permission set), and add broken/clean
canaries plus a wiring assertion that the guard test invokes the detector.

**Trap**: `contains()` proves a string exists somewhere, not that its value is
correct; it also cannot fail on a regression that removes the line.

### HardRuleGuardTest Scanned Only `*Activity.kt`

**Problem**: hardcoded strings and other hard-rule violations in Kotlin sources
that did not end in `Activity.kt` were never checked.

**Root Cause**: the file filter matched only the `*Activity.kt` naming pattern.

**Fix**: scan every `.kt` file under `app/src/main/java`, with a canary fixture
outside `*Activity.kt` that must be detected.

**Trap**: narrowing a glob to "the files we usually check" silently drops every
new class that does not follow the naming convention.

### size-report.ps1 Did Not Assert ABI Presence

**Problem**: the size budget passed even when an expected per-ABI release APK
was missing from `app/build/outputs/apk/release`.

**Root Cause**: the script only iterated over APKs that happened to exist and
checked their sizes; absence was not a failure.

**Fix**: assert the expected ABI APKs are present before evaluating budgets, so a
missing split fails the gate. See BC-031 and BC-037.

**Trap**: "all files that are present are under budget" is not the same as "all
expected files are present".

### CI Ran `lintDebug` Only

**Problem**: release-only lint errors were not caught before a release.

**Root Cause**: the CI workflow invoked `lintDebug`; `lintVitalRelease` was never
run, so issues that appear only in the minified release variant slipped through.

**Fix**: add `lintVitalRelease` to CI. Keep the library module's
`isMinifyEnabled = false` (see the 2026-11-04 note) so lint does not report false
`Instantiatable` errors.

**Trap**: a passing debug lint says nothing about the release variant; do not
treat it as release verification.

### AGP 8.2 Warned on compileSdk 36

**Problem**: the build warned that compileSdk 36 was not officially supported by
the installed Android Gradle Plugin, leaving API-36 behaviour unverified.

**Root Cause**: AGP and Gradle predated official API 36 support.

**Fix**: upgrade AGP and Gradle to versions that officially support
compileSdk/targetSdk 36, and add a Gradle check that fails on an AGP/SDK mismatch
instead of warning.

**Trap**: a warning is not a gate — a green build can still be an unsupported
toolchain combination.

### The Dynamic Harness Only Tested the Debug APK

**Problem**: the emulator walk passed while the release artifact could still
break at runtime (R8 shrinking JNI entry points, a missing native library, or a
wrong ABI split).

**Root Cause**: the harness only installed `app-universal-debug.apk`.

**Fix**: let the harness run against the release APK via `-ApkPath`, add a CI
release smoke test, and make the release workflow block on that smoke. Runtime
native init proves the JNI entry points and `.so` survived R8 and packaging.

**Trap**: a debug APK keeps symbols and rules that R8 strips; a debug green is
not evidence that the shipped artifact starts.

### Nine Exported Activities in the Shipped Manifest

**Problem**: a Craft Anything inspection of the **release APK** found nine
activities with `android:exported="true"` and no intent filters, including the
eight sample activities. They could be launched by any other app on the device.

**Root Cause**: the sample activities had all been declared `exported="true"`
when the API 31 requirement for explicit `exported` values was added, instead of
granting external visibility only to the real entry point. The source manifest
compiled cleanly, so only inspecting the shipped artifact exposed the exposure.

**Fix**: in `app/src/main/AndroidManifest.xml`, keep `MainActivity` as the only
`exported="true"` activity (it owns the `MAIN`/`LAUNCHER` filter) and set the
eight sample activities to `exported="false"`. Verify the compiled manifest in
the release APK, not just the source file.

**Trap**: do not blanket-set `exported="true"` to silence the API 31 install
error — every exported component is part of the app's attack surface. Also do not
assume the source manifest is what ships; check the merged manifest in the
artifact. See BC-035.

### Shell Cannot Launch Non-Exported Sample Activities

**Problem**: after hardening the manifest, `adb shell am start -n
com.lvgl.sample/.showcase.DemoShowcaseActivity` failed with "not exported from
uid 2000", so the dynamic harness could no longer produce the
`Showcase built: 4 tiles` marker.

**Root Cause**: `am start` from the shell is an *external* launch; it must obey
`exported`. Only `MainActivity` is exported now.

**Fix**: `MainActivity.onCreateLvgl()` reads an `Int` intent extra
`SMOKE_SCREEN` and resolves it through the existing
`LvglActivity.screenResolver` map, then starts the target with an **internal**
explicit `Intent`. The harness launches the exported `MainActivity` with
`--ei SMOKE_SCREEN <id>`, so each target activity still gets its real lifecycle.
No screen-to-activity mapping was duplicated and no activity was re-exported.

**Trap**: do not re-export activities to make `am start` work, and do not replace
the activity walk with `setLvglScreen()` calls — that would stop testing lifecycle.

### AGP Upgrade Leaves Stale Optimized Resources

**Problem**: after upgrading AGP 8.2 → 8.10.1, `bundleRelease` failed at
`:app:buildReleasePreBundle` with `IllegalArgumentException: Sequence contains
more than one matching element`.

**Root Cause**: the previous AGP left two copies of the release resource `.ap_`
in `app/build/intermediates/optimized_processed_res/release/` (one at the root,
one under `optimizeReleaseResources/`). `PerModuleBundleTask.getResourcesFile()`
expects exactly one match and refuses the ambiguous set.

**Fix**: `./gradlew clean` before the first post-upgrade full build. CI checks out
clean, so it is unaffected.

**Trap**: a green `assembleRelease` does **not** prove `bundleRelease` works —
run both, and never debug this failure by changing resource shrinking settings.

## Camera Aspect & Motion Session (2026-11-26)

### `getOutputSizes()` Does Not Describe the Captured Region

**Problem**: the overlay was fitted once from a YUV output size and drifted out
of alignment after rotation, zoom or camera switching.

**Root Cause**: `getOutputSizes()` lists sensor output formats; it says nothing
about the active array or the crop region actually delivered in each frame, and
the preview is rotated relative to the sensor.

**Fix**: derive the effective aspect from
`CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE` plus the crop region
reported in a `CaptureResult` callback, publish it through `displayAspect` and
`setDisplayAspectListener { aspect, width, height -> ... }`, and re-fit the
sample overlay from that callback. [BC-014, BC-037]

**Trap**: do not "simplify" this back to output-size matching — a static size
list cannot observe zoom or a streaming crop change.

### Hard-Coded Motion Values Ignore the User's ROM

**Problem**: spring/window timings felt wrong on devices where the user had
changed (or disabled) animations, because the UI kit used fixed durations.

**Root Cause**: LVGL's defaults are independent of `ViewConfiguration`,
`Settings.Global` animation scales and framework duration resources.

**Fix**: `LvglMotionConfig` polls those platform values once, logs them and
pushes them through `LvglEngine.instance.applyMotionConfig()` to the native
`nativeSetMotionConfig` JNI setter; native code applies the fling scale with
`lv_indev_set_scroll_throw()` and drives spring/window durations from the
polled roles. `LvglActivity` installs it by default; apps override with
`setOverride(config)` or opt out with `setEnabled(false)`.

**Trap**: never leave a hard-coded duration in the component kit or hard-code a
fling constant in the port — both defeat accessibility settings and the v1.3.0
port. `V130GuardTest` fails when any of these call paths is missing.

### No Unbounded Waits When Polling Platform Settings

**Problem**: a missing/denied settings read or an unusual framework resource
could stall startup or crash the poll.

**Root Cause**: blocking waits and unchecked platform reads couple LVGL startup
to ROM behaviour the app does not control.

**Fix**: every source is a single-shot read inside `try/catch` with a
documented fallback; a `ContentObserver` re-polls asynchronously on animation
scale changes. No busy loop, no `wait()` without a deadline, no device access.

**Trap**: do not add a retry loop with an unbounded wait to "make sure" a
setting was read — a flake then becomes an ANR instead of a fallback value.



## v1.4.3 - Template Play Readiness & Refresh Requests

### SurfaceHolder Has No `setFrameRate`

**Problem**: `holder.setFrameRate(...)` does not compile (unresolved reference),
even though the platform API name is the same one in every blog post.

**Root Cause**: `setFrameRate(float, int)` is a method of `android.view.Surface`,
not of `SurfaceHolder`. The holder only exposes the surface.

**Fix**: call `holder.surface.setFrameRate(hz, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)`
on API 30+, only while `surface.isValid`. Keep the requested rate as a field and
re-apply it in `surfaceCreated()`: a recreated surface starts at the platform
default.

**Trap**: do not call it from `surfaceChanged()` only - a surface recreated after a
configuration change would lose the vote and silently drop to 60 Hz.

### A ROM May Accept a Refresh Request and Drop It

**Problem**: `LvglGameActivity` requested the panel's 120 Hz mode and the
render loop stayed at 60 (`pacing: ... interval=16.67ms`).

**Root Cause**: `preferredDisplayModeId` changes the *display* mode, and the
compositor keeps its own vote for the rendering layer; a vendor refresh-rate
controller can then return to 60 Hz. On the Z2465N (Unisoc/ZTE) that controller
keeps `ScreenRefreshRateController_resultFps=60`,
`ro.surface_flinger.game_default_frame_rate_override=60`, and refuses the
package: `cmd game mode performance com.lvgl.sample` answers *"not supported"*.
`cmd display set-user-preferred-display-mode 1080 2392 120` fails inside the
vendor's shell command with a `SecurityException`.

**Fix**: request the rate twice - the display mode on the window and
`Surface.setFrameRate` on the rendering surface - re-issue both on `onResume()`,
and log both (`LvglGame`, `LvglSurfaceView`). `LvglMotionConfig` then reports and
pushes the rate the panel actually runs at.

**Trap**: a panel that *supports* 120 Hz does not run at 120 Hz. Never report a
refresh-rate number that `dumpsys display` did not show; the observer following a
mode change (60 -> 120 -> 60) proves the listener, not sustained 120 fps.

### The Play Gate Is Per Module

**Problem**: `template/` was not checked by any Play rule, and the permission set
was hardcoded to `CAMERA` in the detector, so an app needing `INTERNET` could
not reuse the gate.

**Root Cause**: the detector took raw file texts for one app and used the
sample's paths and permission list.

**Fix**: `GuardRules.detectPlayComplianceViolations(module, ...)` takes a
`PlayModule(prefix, allowedPermissions, requireLauncherQueries, launcherActivity,
requiredActivityFile, requiredFiles)`. `PlayComplianceGuardTest` covers the
sample (`prefix = ""`), `TemplatePlayComplianceGuardTest` covers `template/` with
an empty permission set. `tools/verify.ps1` builds the template as a release.

**Trap**: never fork the detector for a second module, and never add a permission
to `allowedPermissions` without a line in that module's manifest and privacy
policy. The prefix is real: a canary proves a prefixed module cannot read the
sample app's files. [BC-043]

### A Dynamic Palette Cannot Reuse the Baseline On-Colour

**Problem**: on a wallpaper-derived brown accent, a checked switch drew a
dark-violet thumb and an unchecked switch looked selected.

**Root Cause**: `MaterialPalette.dynamic()` kept the baseline scheme's
`onPrimary` (`0xFF381E72`) and assigned `system_accent3_500` to
`surfaceVariant`. Both are violet-saturated values that have nothing to do with
the wallpaper.

**Fix**: `contrastingInk(background)` picks near-black or near-white by WCAG
relative luminance for every on-role, and `surfaceVariant` is a 12-18% tint of
the surface. `MaterialPaletteTest` asserts a >= 4.5:1 ratio for six accents.

**Trap**: never hardcode an on-colour for a dynamic palette; the accent changes
with the wallpaper. If a control's label disappears, compare it with the actual
background luminance, not the role name. [BC-045]

### A Request Before the Native Handle Exists Was Dropped

**Problem**: a screen opened on a cold start showed the built-in dashboard
instead of the activity's own screen; a warm navigation was always correct.

**Root Cause**: `LvglActivity.onCreateLvgl()` runs before the first surface, so
`nativeCreate()` has not returned a handle yet. `LvglEngine.setScreen()` (and
`setStatusText`/`setBatteryLevel`) returned early when `nativeHandle == 0L`, and
the native cache that is supposed to remember the request never saw it. The
resumed activity then built `SCREEN_HOME`.

**Fix**: the engine keeps `@Volatile` pending values and applies them in
`initialize()` after the app screens are registered; `shutdown()` clears them.
The device walk force-stops between screens, so every launch is a cold start and
the walk asserts the native `screen transition id=<expected>` line.

**Trap**: any `if (nativeHandle != 0L)` early return is a candidate for a cold-
start bug. Cache first, forward when possible. [BC-046]

### Two App Screens Must Not Share One Screen Id

**Problem**: the drawing screen and the licences screen both used `SCREEN_ID =
1001`, and the Hybrid activity's second screen used 1003 (the drawing route).

**Root Cause**: `LvglUi.registerScreen()` is process-wide, keyed by id. The second
registration replaced the first tree, and `unregisterScreen()` from one activity
removed the other's screen. A walk then failed with "the display never built
screen 1003" while the resumed activity was the drawing screen - it had built
1001.

**Fix**: one id per app screen (1000 App Demo, 1001 Licenses, 1002/1006 Hybrid,
1003 Drawing, 1004 Full bleed, 1100 IME), enforced by `AppScreenIdGuardTest`,
which scans for duplicate `SCREEN_ID`/`SCREEN_*` constants >= 1000.

**Trap**: when a resumed activity shows another screen's content, check for a
duplicate app screen id before touching the display code. [BC-047]

### A Surface-Size Rebuild Used the Previous Screen

**Problem**: a cold start sometimes showed the previous screen; 4 of 6 launches
of the showcase/demo screens were wrong on a 1080x2392 device.

**Root Cause**: hiding the status bar after launch grows the SurfaceView
(2216 -> 2392 px). That takes the size-change path in `nativeInitDisplay()`, which
stops the render thread, clears the task queue (dropping the queued rebuild for
the requested screen) and rebuilds from `pendingScreenId` - but `rebuild_screen()`
had already reset it to -1 after the first build, so the rebuild used
`currentScreenId`: the previous screen.

**Fix**: clear `pendingScreenId` only when the build satisfied it. The request
then survives the size change and the rebuild builds it. Verified with 20 cold
starts across five screens (all correct).

**Trap**: a screen request that only lives in the render task queue is lost on
every display rebuild. [BC-048]

