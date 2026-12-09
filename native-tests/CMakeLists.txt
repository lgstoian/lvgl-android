# Host-side native tests for the LVGL Android Framework.
#
# Builds the production LVGL configuration and the platform-independent native
# sources (UI kit, showcase, window and animation engine, app-screen renderer)
# into one executable, with the Android-only pieces stubbed.
#
#   cmake -S native-tests -B native-tests/build -G Ninja
#   cmake --build native-tests/build
#   native-tests/build/native_tests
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

add_executable(native_tests
    ${LVGL_SOURCES}
    ${CPP_DIR}/demo_ui.cpp
    ${CPP_DIR}/demo_showcase.cpp
    ${CPP_DIR}/lvgl_ui.cpp
    ${CPP_DIR}/lvgl_anim.cpp
    ${CPP_DIR}/lvgl_window.cpp
    stubs.cpp
    tracked_alloc.cpp
    test_main.cpp
)

target_include_directories(native_tests PRIVATE
    ${LVGL_ROOT_DIR}/include
    ${CPP_DIR}
    ${CMAKE_CURRENT_SOURCE_DIR}/shim
)

target_compile_definitions(native_tests PRIVATE
    LV_CONF_INCLUDE_SIMPLE
    LV_KCONFIG_IGNORE
    LV_ASSERT_CUSTOM_INCLUDE="lv_assert_handler.h"
)

if(MSVC)
    target_compile_options(native_tests PRIVATE /W3)
else()
    target_compile_options(native_tests PRIVATE
        -Wall -Wextra -Wno-unused-parameter -Wno-sign-compare
        -Wno-missing-field-initializers
        -include ${CMAKE_CURRENT_SOURCE_DIR}/shim/compat.h)
endif()

option(NATIVE_TESTS_ASAN "Build the native tests with AddressSanitizer" OFF)
if(NATIVE_TESTS_ASAN)
    target_compile_options(native_tests PRIVATE -fsanitize=address -fno-omit-frame-pointer -g)
    target_link_options(native_tests PRIVATE -fsanitize=address)
endif()

find_package(Threads REQUIRED)
target_link_libraries(native_tests PRIVATE Threads::Threads)
