/*
 * Copyright (c) 2026 LVGL Android Framework Contributors
 * SPDX-License-Identifier: MIT
 *
 * Test-only allocation tracker (see tracked_alloc.cpp).
 */
#pragma once

#include <cstddef>

/** True when [p] is a live LVGL allocation (allocated and not yet freed). */
bool lvgl_test_is_live(const void* p);

/** Number of live LVGL allocations; zero after lv_deinit() on a clean run. */
size_t lvgl_test_live_count();
