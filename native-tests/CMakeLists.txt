# Host-side native tests and the offscreen renderer for the LVGL Android
# Framework.
#
# Builds the production LVGL configuration and the platform-independent native
# sources (UI kit, showcase, window and animation engine, app-screen renderer)
# into one object library, with the Android-only pieces stubbed, then links two
# executables against it:
#
#   native_tests  the regression tests (test_main.cpp)
#   lvgl_render   renders a screen to a PNG for the design loop (render_main.cpp)
#
#   cmake -S native-tests -B native-tests/build -G Ninja
#   cmake --build native-tests/build
#   native-tests/build/native_tests
#   native-tests/build/lvgl_render json:face.json out.png 600 600 440
#
# On Linux CI add -DNATIVE_TESTS_ASAN=ON to catch memory errors.
cmake_minimum_required(VERSION 3.22)
project(lvgl_android_native_tests C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_C_STANDARD 11)

set(LVGL_ROOT_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../lvgl)
set(CPP_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../lvgl-android/src/main/cpp)

# Mirror the module's LVGL source glob so the test binary renders with the same
# code the APK ships. lv_conf.h gates what is compiled.
file(GLOB_RECURSE LVGL_SOURCES CONFIGURE_DEPENDS
    ${LVGL_ROOT_DIR}/src/core/*.c
    ${LVGL_ROOT_DIR}/src/draw/*.c
    ${LVGL_ROOT_DIR}/src/font/*.c
    ${LVGL_ROOT_DIR}/src/indev/*.c
    ${LVGL_ROOT_DIR}/src/layouts/*.c
    ${LVGL_ROOT_DIR}/src/misc/*.c
    ${LVGL_ROOT_DIR}/src/osal/*.c
    ${LVGL_ROOT_DIR}/src/stdlib/*.c
    ${LVGL_ROOT_DIR}/src/themes/*.c
    ${LVGL_ROOT_DIR}/src/tick/*.c
    ${LVGL_ROOT_DIR}/src/widgets/*.c
    ${LVGL_ROOT_DIR}/src/image/*.c
    ${LVGL_ROOT_DIR}/src/*.c
)

# Replace LVGL's plain CLIB allocator with the tracking one from
# tracked_alloc.cpp, so the tests can detect use-after-free and double free.
list(FILTER LVGL_SOURCES EXCLUDE REGEX "lv_mem_core_clib\\.c$")

# An OBJECT library, not a static one: every LVGL translation unit must be
# linked even when nothing references it directly, and archive semantics would
# drop the ones only pulled in through lv_conf.h pointers.
add_library(lvgl_android_host_objs OBJECT
    ${LVGL_SOURCES}
    ${CPP_DIR}/demo_ui.cpp
    ${CPP_DIR}/demo_showcase.cpp
    ${CPP_DIR}/lvgl_ui.cpp
    ${CPP_DIR}/lvgl_anim.cpp
    ${CPP_DIR}/lvgl_window.cpp
    stubs.cpp
    tracked_alloc.cpp
)

target_include_directories(lvgl_android_host_objs PUBLIC
    ${LVGL_ROOT_DIR}/include
    ${CPP_DIR}
    ${CMAKE_CURRENT_SOURCE_DIR}/shim
)

target_compile_definitions(lvgl_android_host_objs PUBLIC
    LV_CONF_INCLUDE_SIMPLE
    LV_KCONFIG_IGNORE
    LV_ASSERT_CUSTOM_INCLUDE="lv_assert_handler.h"
)

if(MSVC)
    target_compile_options(lvgl_android_host_objs PRIVATE /W3)
else()
    target_compile_options(lvgl_android_host_objs PRIVATE
        -Wall -Wextra -Wno-unused-parameter -Wno-sign-compare
        -Wno-missing-field-initializers
        -include ${CMAKE_CURRENT_SOURCE_DIR}/shim/compat.h)
endif()

find_package(Threads REQUIRED)
target_link_libraries(lvgl_android_host_objs PUBLIC Threads::Threads)

option(NATIVE_TESTS_ASAN "Build the native tests with AddressSanitizer" OFF)
if(NATIVE_TESTS_ASAN)
    if(MSVC)
        # MSVC ships its own ASan runtime with the compiler.
        target_compile_options(lvgl_android_host_objs PRIVATE /fsanitize=address /Zi)
        target_link_options(lvgl_android_host_objs PUBLIC /fsanitize=address)
    else()
        # GCC without libasan fails at link time with "cannot find -lasan",
        # which hides the real cause. Probe the runtime and say what is missing.
        execute_process(
            COMMAND ${CMAKE_C_COMPILER} -print-file-name=libasan.so
            OUTPUT_VARIABLE ASAN_RUNTIME
            OUTPUT_STRIP_TRAILING_WHITESPACE
            ERROR_QUIET
        )
        if(NOT ASAN_RUNTIME OR NOT EXISTS "${ASAN_RUNTIME}")
            message(FATAL_ERROR
                "NATIVE_TESTS_ASAN=ON but ${CMAKE_C_COMPILER} has no AddressSanitizer "
                "runtime (looked for '${ASAN_RUNTIME}'). Install it (Linux: libasan / "
                "gcc or clang) or run tools/native-asan.sh inside WSL/Linux - a Windows "
                "mingw gcc typically ships without libasan.")
        endif()
        target_compile_options(lvgl_android_host_objs PRIVATE -fsanitize=address -fno-omit-frame-pointer -g)
        target_link_options(lvgl_android_host_objs PUBLIC -fsanitize=address)
    endif()
endif()

add_executable(native_tests test_main.cpp)
target_link_libraries(native_tests PRIVATE lvgl_android_host_objs)

add_executable(lvgl_render render_main.cpp)
target_link_libraries(lvgl_render PRIVATE lvgl_android_host_objs)
