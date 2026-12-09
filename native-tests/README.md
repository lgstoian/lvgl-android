# Native tests

Host-side tests for the platform-independent native code. They compile **real
LVGL** with the production `lv_conf.h` and the real UI sources (`demo_ui.cpp`,
`demo_showcase.cpp`, `lvgl_ui.cpp`, `lvgl_anim.cpp`, `lvgl_window.cpp`), and
stub only the Android layer (`android/log.h`, the JNI event emitters).

This is the layer the Kotlin guard tests cannot see: object lifetime,
double deletes, and screen build/teardown across every built-in screen.

## Run

Any host with a C++17 compiler, CMake 3.22+ and Ninja/Make:

```powershell
cmake -S native-tests -B native-tests/build -G Ninja -DCMAKE_BUILD_TYPE=Debug
cmake --build native-tests/build
native-tests\build\native_tests.exe
```

On Linux, add AddressSanitizer to catch use-after-free and double free:

```bash
cmake -S native-tests -B native-tests/build -DCMAKE_BUILD_TYPE=Debug -DNATIVE_TESTS_ASAN=ON
cmake --build native-tests/build -j
native-tests/build/native_tests
```

CI runs the sanitizer build in the `native` job. The Android build itself does
not include this directory.

## What is covered

| Test | Regression it protects |
| --- | --- |
| `snackbar_action_leaves_no_timer` | Action click deletes the snackbar; its one-shot timer must not delete it again. |
| `grid_sizes_children_not_itself` | `LV_EVENT_CHILD_CREATED` targets the parent and passes the child; the grid must size the child. |
| `every_screen_builds_and_rebuilds` | Every built-in screen builds twice, runs its timers and is torn down cleanly. |
| `layout_report_is_well_formed` | The layout lint returns a well-formed JSON report and finds no issues on the dashboard. |

## Adding a test

Add a `static void test_*()` function in `test_main.cpp`, register it in the
`tests[]` table in `main()`, and prefer `CHECK` over raw `assert` (raw
`assert` is compiled out in release). Keep the harness deterministic: drive
LVGL with the fake tick (`pump(ms)`), never with wall-clock sleeps.
