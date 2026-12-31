/*
 * Copyright (c) 2026 LVGL Android Framework Contributors
 * SPDX-License-Identifier: MIT
 *
 * This file is part of the LVGL Android Framework.
 * See LICENSE in the project root for full license information.
 *
 * Android-only entry points stubbed for the host build. In the APK these are
 * implemented in lvgl_port.cpp on top of JNI.
 */
#include "demo_ui.h"

#include <cstdio>
#include <string>
#include <vector>

namespace lvgl_android {

/* Host-side event recorder. The production implementation forwards each event
 * to Kotlin over JNI; the tests read this vector to prove that a native
 * timeline emits its completion/cancellation events once and only once.
 * Format: "<screen_id>|<node_id>|<type>|<value>" (node_id is the timeline tag
 * for animEnd/animCancel). */
std::vector<std::string> g_uiEvents;

void ui_emit_event(int screen_id, const char* node_id,
                   const char* type, int value) {
    char buf[160];
    std::snprintf(buf, sizeof(buf), "%d|%s|%s|%d",
                  screen_id, node_id ? node_id : "", type ? type : "", value);
    g_uiEvents.push_back(buf);
}

void ui_emit_launcher_event(const char* /*package_name*/) {}

} /* namespace lvgl_android */
