/*
 * Copyright (c) 2026 LVGL Android Framework Contributors
 * SPDX-License-Identifier: MIT
 *
 * Android-only entry points stubbed for the host build. In the APK these are
 * implemented in lvgl_port.cpp on top of JNI.
 */
#include "demo_ui.h"

namespace lvgl_android {

void ui_emit_event(int /*screen_id*/, const char* /*node_id*/,
                   const char* /*type*/, int /*value*/) {}

void ui_emit_launcher_event(const char* /*package_name*/) {}

} /* namespace lvgl_android */
