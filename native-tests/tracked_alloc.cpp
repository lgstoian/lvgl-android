/*
 * Copyright (c) 2026 LVGL Android Framework Contributors
 * SPDX-License-Identifier: MIT
 *
 * Allocation tracker used instead of LVGL's plain CLIB allocator in the host
 * tests. It keeps a live-allocation set, poisons freed blocks and aborts on a
 * double free or a free of an unknown pointer, so a use-after-free becomes a
 * deterministic test failure instead of an intermittent heap corruption.
 */
#include "tracked_alloc.h"

#include "lvgl/lvgl.h"

#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <mutex>
#include <unordered_map>

namespace {

std::mutex g_mutex;
std::unordered_map<void*, size_t> g_live;

void track(void* p, size_t size) {
    if (!p) return;
    std::lock_guard<std::mutex> lock(g_mutex);
    g_live[p] = size;
}

bool untrack(void* p, size_t* size) {
    std::lock_guard<std::mutex> lock(g_mutex);
    auto it = g_live.find(p);
    if (it == g_live.end()) return false;
    if (size) *size = it->second;
    g_live.erase(it);
    return true;
}

}  // namespace

bool lvgl_test_is_live(const void* p) {
    std::lock_guard<std::mutex> lock(g_mutex);
    return g_live.find(const_cast<void*>(p)) != g_live.end();
}

size_t lvgl_test_live_count() {
    std::lock_guard<std::mutex> lock(g_mutex);
    return g_live.size();
}

extern "C" {

void lv_mem_init(void) {}
void lv_mem_deinit(void) {}

lv_mem_pool_t lv_mem_add_pool(void* /*mem*/, size_t /*bytes*/) { return nullptr; }
void lv_mem_remove_pool(lv_mem_pool_t /*pool*/) {}

void* lv_malloc_core(size_t size) {
    void* p = std::malloc(size);
    track(p, size);
    return p;
}

void* lv_realloc_core(void* p, size_t new_size) {
    if (!p) return lv_malloc_core(new_size);
    size_t old_size = 0;
    if (!untrack(p, &old_size)) {
        std::fprintf(stderr, "TRACKER: realloc of unknown pointer %p\n", p);
        std::abort();
    }
    void* q = std::realloc(p, new_size);
    if (!q) {
        track(p, old_size);   /* the original block is still valid */
        return nullptr;
    }
    track(q, new_size);
    return q;
}

void lv_free_core(void* p) {
    if (!p) return;
    size_t size = 0;
    if (!untrack(p, &size)) {
        std::fprintf(stderr, "TRACKER: free of unknown or already freed pointer %p\n", p);
        std::abort();
    }
    /* Poison so a later read through a dangling pointer is visible. */
    std::memset(p, 0xDD, size);
    std::free(p);
}

void lv_mem_monitor_core(lv_mem_monitor_t* mon_p) {
    if (!mon_p) return;
    std::memset(mon_p, 0, sizeof(*mon_p));
}

lv_result_t lv_mem_test_core(void) {
    return LV_RESULT_OK;
}

}  // extern "C"
