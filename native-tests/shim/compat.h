/*
 * Copyright (c) 2026 LVGL Android Framework Contributors
 * SPDX-License-Identifier: MIT
 *
 * Portability shims force-included into the host test build only. Android
 * (bionic) provides these POSIX functions; MinGW does not.
 */
#ifndef LVGL_ANDROID_TEST_COMPAT_H
#define LVGL_ANDROID_TEST_COMPAT_H

#if defined(_WIN32)
#include <time.h>
static inline struct tm* localtime_r(const time_t* t, struct tm* out) {
    return localtime_s(out, t) == 0 ? out : 0;
}
#endif

#endif
