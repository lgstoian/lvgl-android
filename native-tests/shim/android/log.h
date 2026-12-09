/*
 * Copyright (c) 2026 LVGL Android Framework Contributors
 * SPDX-License-Identifier: MIT
 *
 * Host stand-in for <android/log.h>: the native sources log through
 * __android_log_print, so the test build redirects it to stderr.
 * Written in C so it can be included by both LVGL's C sources and our C++.
 */
#ifndef LVGL_ANDROID_TEST_ANDROID_LOG_H
#define LVGL_ANDROID_TEST_ANDROID_LOG_H

#include <stdarg.h>
#include <stdio.h>

enum {
    ANDROID_LOG_UNKNOWN = 0,
    ANDROID_LOG_DEFAULT,
    ANDROID_LOG_VERBOSE,
    ANDROID_LOG_DEBUG,
    ANDROID_LOG_INFO,
    ANDROID_LOG_WARN,
    ANDROID_LOG_ERROR,
    ANDROID_LOG_FATAL,
    ANDROID_LOG_SILENT,
};

static inline int __android_log_print(int prio, const char* tag, const char* fmt, ...) {
    va_list args;
    (void)prio;
    fprintf(stderr, "[%s] ", tag ? tag : "native");
    va_start(args, fmt);
    vfprintf(stderr, fmt, args);
    va_end(args);
    fputc('\n', stderr);
    return 0;
}

#endif
