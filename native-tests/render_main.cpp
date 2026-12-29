/*
 * Copyright (c) 2026 LVGL Android Framework Contributors
 * SPDX-License-Identifier: MIT
 *
 * Host-side offscreen renderer.
 *
 * Renders a screen with real LVGL and the production lv_conf.h and writes the
 * result to a PNG. This is the design loop for screens that are hard to iterate
 * on a device: the emulator renders at a few frames per second under software
 * GL, so a visual change costs minutes there and seconds here.
 *
 * The screen comes either from a built-in id or from the same JSON wire format
 * the Kotlin `LvglUi` DSL produces, so what is rendered here is what ships.
 *
 *   lvgl_render builtin:1 out.png [width] [height] [dpi]
 *   lvgl_render json:face.json out.png 600 600 440
 *
 * Options (before the positional arguments):
 *   --dark        render with the dark Material palette
 *   --lint        print the layout-lint report to stdout as JSON
 *   --full-bleed  register the JSON screen without the status bar and app bar
 */
#include "demo_ui.h"
#include "lvgl/lvgl.h"
#include "png_writer.h"

#include <cstdint>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <string>
#include <vector>

using namespace lvgl_android;

namespace {

constexpr int kAppId = 1000;

int g_width = 1080;
int g_height = 2340;
int g_dpi = 440;

/* FULL render mode: LVGL draws the whole screen into this buffer and hands it
 * to the flush callback, which is where the PNG is written. */
std::vector<uint8_t> g_frame;
const char* g_out_path = nullptr;
bool g_wrote_png = false;
bool g_want_lint = false;
bool g_full_bleed = false;

uint32_t tick_cb() { return 0; }

void flush_cb(lv_display_t* disp, const lv_area_t* area, uint8_t* px_map) {
    /* FULL mode always presents the whole screen in one call. */
    const int w = g_width;
    const int h = g_height;
    if (g_out_path && !g_wrote_png && px_map) {
        std::vector<uint8_t> rgb(static_cast<size_t>(w) * h * 3);
        /* LVGL's XRGB8888 is {B,G,R,X} in memory on little-endian. */
        for (size_t i = 0, n = static_cast<size_t>(w) * h; i < n; ++i) {
            rgb[i * 3 + 0] = px_map[i * 4 + 2];
            rgb[i * 3 + 1] = px_map[i * 4 + 1];
            rgb[i * 3 + 2] = px_map[i * 4 + 0];
        }
        g_wrote_png = lvgl_render::write_png_rgb(g_out_path, w, h, rgb.data());
        if (!g_wrote_png) std::fprintf(stderr, "render: cannot write %s\n", g_out_path);
    }
    (void)area;
    lv_display_flush_ready(disp);
}

bool read_file(const char* path, std::string& out) {
    std::ifstream in(path, std::ios::binary);
    if (!in) return false;
    out.assign(std::istreambuf_iterator<char>(in), std::istreambuf_iterator<char>());
    return true;
}

void print_usage() {
    std::fprintf(stderr,
                 "usage: lvgl_render [--dark] [--lint] <builtin:N|json:PATH> OUT.png "
                 "[width] [height] [dpi]\n");
}

} /* namespace */

int main(int argc, char** argv) {
    bool dark = false;
    std::vector<const char*> positional;

    for (int i = 1; i < argc; ++i) {
        if (std::strcmp(argv[i], "--dark") == 0) {
            dark = true;
        } else if (std::strcmp(argv[i], "--lint") == 0) {
            g_want_lint = true;
        } else if (std::strcmp(argv[i], "--full-bleed") == 0) {
            g_full_bleed = true;
        } else {
            positional.push_back(argv[i]);
        }
    }

    if (positional.size() < 2) {
        print_usage();
        return 2;
    }

    const std::string mode = positional[0];
    g_out_path = positional[1];
    if (positional.size() > 2) g_width = std::atoi(positional[2]);
    if (positional.size() > 3) g_height = std::atoi(positional[3]);
    if (positional.size() > 4) g_dpi = std::atoi(positional[4]);
    if (g_width <= 0 || g_height <= 0) {
        std::fprintf(stderr, "render: bad size %dx%d\n", g_width, g_height);
        return 2;
    }

    std::string json;
    int builtin_id = -1;
    if (mode.rfind("builtin:", 0) == 0) {
        builtin_id = std::atoi(mode.c_str() + 8);
    } else if (mode.rfind("json:", 0) == 0) {
        if (!read_file(mode.c_str() + 5, json)) {
            std::fprintf(stderr, "render: cannot read %s\n", mode.c_str() + 5);
            return 2;
        }
    } else {
        print_usage();
        return 2;
    }

    lv_init();
    lv_tick_set_cb(tick_cb);

    g_frame.assign(static_cast<size_t>(g_width) * g_height * 4, 0);
    lv_display_t* disp = lv_display_create(g_width, g_height);
    lv_display_set_buffers(disp, g_frame.data(), nullptr, g_frame.size(),
                           LV_DISPLAY_RENDER_MODE_FULL);
    lv_display_set_flush_cb(disp, flush_cb);
    lv_display_set_dpi(disp, g_dpi);
    lv_display_set_color_format(disp, LV_COLOR_FORMAT_XRGB8888);

    UiTheme theme{};
    theme.dark_mode = dark;
    if (dark) {
        /* The dark Material baseline; only the roles the scaffold uses matter
         * here, the dial's own colours are explicit. */
        theme.primary = 0xD0BCFF;
        theme.secondary = 0xCCC2DC;
    }

    const int screen_id = (builtin_id >= 0) ? builtin_id : kAppId;
    if (builtin_id < 0) {
        ui_register_app_screen(kAppId, "", false, g_full_bleed, json.c_str());
    }

    launch_screen(screen_id, g_dpi, theme);
    lv_obj_invalidate(lv_screen_active());
    lv_refr_now(disp);

    if (g_want_lint) {
        std::vector<char> buf(65536);
        ui_layout_report_json(lv_screen_active(), buf.data(), buf.size());
        std::printf("%s\n", buf.data());
    }

    if (!g_wrote_png) {
        std::fprintf(stderr, "render: no frame was presented\n");
        lv_deinit();
        return 1;
    }

    lv_deinit();
    std::printf("render: wrote %s (%dx%d, dpi %d)\n", g_out_path, g_width, g_height, g_dpi);
    return 0;
}
