/*
 * Copyright (c) 2026 LVGL Android Framework Contributors
 * SPDX-License-Identifier: MIT
 *
 * Host-side native tests for the LVGL Android Framework.
 *
 * The Android-only layer (JNI bridge, ANativeWindow, SurfaceView) is stubbed,
 * but the UI kit, screen builders, window and animation engine are the real
 * production sources rendered by real LVGL with the production lv_conf.h.
 *
 * Under AddressSanitizer (Linux CI, -DNATIVE_TESTS_ASAN=ON) these tests also
 * catch use-after-free, double free and leaks in screen construction and
 * teardown - the class of bug the Kotlin guard tests cannot see.
 */
#include "demo_ui.h"
#include "lvgl_anim.h"
#include "lvgl_window.h"
#include "tracked_alloc.h"
#include "lvgl/lvgl.h"

#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>

using namespace lvgl_android;

static int g_failures = 0;

#define CHECK(cond)                                                          \
    do {                                                                     \
        if (!(cond)) {                                                       \
            std::fprintf(stderr, "FAIL %s:%d: %s\n", __FILE__, __LINE__, #cond); \
            ++g_failures;                                                    \
        }                                                                    \
    } while (0)

/* ---- Test harness -------------------------------------------------------- */

static uint32_t g_tick = 0;

static uint32_t tick_cb() { return g_tick; }

static void flush_cb(lv_display_t* disp, const lv_area_t* /*area*/, uint8_t* /*px_map*/) {
    lv_display_flush_ready(disp);
}

static constexpr int kWidth = 1080;
static constexpr int kHeight = 2340;
static constexpr int kDpi = 440;
static uint8_t g_draw_buf[kWidth * 20 * 4];

static void setup_display() {
    lv_init();
    lv_tick_set_cb(tick_cb);
    lv_display_t* disp = lv_display_create(kWidth, kHeight);
    lv_display_set_buffers(disp, g_draw_buf, nullptr, sizeof(g_draw_buf),
                           LV_DISPLAY_RENDER_MODE_PARTIAL);
    lv_display_set_flush_cb(disp, flush_cb);
    lv_display_set_dpi(disp, kDpi);
}

/* Advance the fake clock and let every due LVGL timer run. */
static void pump(int ms) {
    g_tick += static_cast<uint32_t>(ms);
    for (int i = 0; i < 4; ++i) lv_timer_handler();
}

static void build_home() {
    UiTheme theme{};
    launch_screen(0, kDpi, theme);
    pump(120);
}

/* ---- Tree integrity ------------------------------------------------------- */

/* Walks the LVGL tree and reports children that are no longer live
 * allocations. With the tracking allocator this catches a dangling child
 * pointer before it is dereferenced. */
static int check_tree(lv_obj_t* obj, int depth = 0) {
    if (!lvgl_test_is_live(obj)) {
        std::fprintf(stderr, "STALE lv_obj %p at depth %d\n",
                     static_cast<void*>(obj), depth);
        return 1;
    }
    int bad = 0;
    const uint32_t count = lv_obj_get_child_count(obj);
    for (uint32_t i = 0; i < count; ++i) {
        lv_obj_t* child = lv_obj_get_child(obj, i);
        if (!child) continue;
        if (!lvgl_test_is_live(child)) {
            std::fprintf(stderr, "STALE child %p of parent %p index %u\n",
                         static_cast<void*>(child), static_cast<void*>(obj), i);
            ++bad;
            continue;
        }
        bad += check_tree(child, depth + 1);
    }
    return bad;
}

/* ---- Injected pointer input ----------------------------------------------- */

static lv_point_t g_input_point = {0, 0};
static lv_indev_state_t g_input_state = LV_INDEV_STATE_RELEASED;
static lv_indev_t* g_indev = nullptr;

static void input_read_cb(lv_indev_t* /*indev*/, lv_indev_data_t* data) {
    data->point = g_input_point;
    data->state = g_input_state;
}

static void make_input() {
    if (g_indev) return;
    g_indev = lv_indev_create();
    lv_indev_set_type(g_indev, LV_INDEV_TYPE_POINTER);
    lv_indev_set_read_cb(g_indev, input_read_cb);
}

static void tap(lv_obj_t* target) {
    lv_area_t coords;
    lv_obj_get_coords(target, &coords);
    g_input_point.x = (coords.x1 + coords.x2) / 2;
    g_input_point.y = (coords.y1 + coords.y2) / 2;
    g_input_state = LV_INDEV_STATE_PRESSED;
    pump(50);
    g_input_state = LV_INDEV_STATE_RELEASED;
    pump(50);
}

/* First wide (48%) panel - the showcase tile containers. */
static lv_obj_t* find_tile(lv_obj_t* root) {
    const uint32_t count = lv_obj_get_child_count(root);
    for (uint32_t i = 0; i < count; ++i) {
        lv_obj_t* child = lv_obj_get_child(root, i);
        if (!child) continue;
        lv_obj_t* parent = lv_obj_get_parent(child);
        const int parent_w = parent ? lv_obj_get_width(parent) : 0;
        if (parent_w > 0 && lv_obj_get_height(child) > 150 &&
            lv_obj_is_clickable(child)) {
            const int ratio = lv_obj_get_width(child) * 100 / parent_w;
            if (ratio >= 40 && ratio <= 50) return child;
        }
        if (lv_obj_t* found = find_tile(child)) return found;
    }
    return nullptr;
}

/* Temporary diagnostic: every object with its geometry and clickability. */
static void dump_tree(lv_obj_t* root, int depth = 0) {
    const uint32_t count = lv_obj_get_child_count(root);
    for (uint32_t i = 0; i < count; ++i) {
        lv_obj_t* child = lv_obj_get_child(root, i);
        if (!child) continue;
        const int cw = lv_obj_get_width(child);
        const int ch = lv_obj_get_height(child);
        const int pw = lv_obj_get_width(root);
        std::fprintf(stderr, "%*s#%u %p %dx%d ratio=%d clickable=%d\n", depth * 2, "",
                     i, static_cast<void*>(child), cw, ch,
                     pw > 0 ? cw * 100 / pw : -1,
                     lv_obj_is_clickable(child) ? 1 : 0);
        if (depth < 3) dump_tree(child, depth + 1);
    }
}

/* ---- Tests --------------------------------------------------------------- */

/*
 * Regression for the snackbar use-after-free: tapping the action deletes the
 * snackbar, and its one-shot auto-dismiss timer must die with it. Before the
 * fix, the timer fired 4 s later and deleted the freed object.
 */
static void test_snackbar_action_leaves_no_timer() {
    build_home();
    lv_obj_t* parent = lv_obj_create(lv_screen_active());
    lv_obj_set_size(parent, kWidth, kHeight - 120);
    lv_obj_update_layout(parent);

    lv_obj_t* snackbar = ui_make_snackbar(parent, "Saved", "Undo", nullptr, nullptr);
    CHECK(snackbar != nullptr);

    lv_obj_t* action = nullptr;
    for (uint32_t i = 0; i < lv_obj_get_child_count(snackbar); ++i) {
        lv_obj_t* child = lv_obj_get_child(snackbar, i);
        if (lv_obj_get_user_data(child) ==
            reinterpret_cast<void*>(static_cast<intptr_t>(1))) {
            action = child;
        }
    }
    CHECK(action != nullptr);
    if (action) lv_obj_send_event(action, LV_EVENT_CLICKED, nullptr);

    /* Would run the stale timer before the fix. */
    pump(5000);

    lv_obj_delete(parent);
    pump(1000);
}

/*
 * Regression for grid_child_created: LVGL sends LV_EVENT_CHILD_CREATED to the
 * parent and passes the child as the event parameter. The handler used to
 * resize the grid itself and never the child.
 */
static void test_grid_sizes_children_not_itself() {
    build_home();
    lv_obj_t* parent = lv_obj_create(lv_screen_active());
    lv_obj_set_size(parent, 400, 400);
    lv_obj_update_layout(parent);

    lv_obj_t* grid = ui_make_grid(parent, 2, UI_SPACE_SM, 80, 60);
    lv_obj_update_layout(grid);
    const int grid_w = lv_obj_get_width(grid);

    lv_obj_t* child = lv_obj_create(grid);
    lv_obj_update_layout(grid);

    CHECK(lv_obj_get_width(child) == ui_dpx(80, kDpi));
    CHECK(lv_obj_get_height(child) == ui_dpx(60, kDpi));
    /* The grid's width is set by its parent; only its height is content-sized. */
    CHECK(lv_obj_get_width(grid) == grid_w);

    lv_obj_delete(parent);
    pump(100);
}

/*
 * Regression for the LVGL 9.6.1 dropdown fix: replacing the options while the
 * list is open must re-point the list's label at the new option string. In
 * 9.6.0 the label kept pointing at the freed string, so the popup showed stale
 * text and AddressSanitizer reported a use-after-free.
 */
static void test_dropdown_options_replaced_while_open() {
    lv_obj_t* dd = lv_dropdown_create(lv_screen_active());
    lv_dropdown_set_options(dd, "Alpha\nBeta");
    lv_dropdown_set_selected(dd, 1);
    lv_dropdown_open(dd);
    lv_obj_update_layout(dd);

    /* Replace the options while the popup is open. */
    lv_dropdown_set_options(dd, "One\nTwo\nThree");
    lv_obj_update_layout(dd);
    pump(16);

    lv_obj_t* list = lv_dropdown_get_list(dd);
    CHECK(list != nullptr);
    if (list) {
        lv_obj_t* label = lv_obj_get_child(list, 0);
        CHECK(label != nullptr);
        if (label) {
            const char* text = lv_label_get_text(label);
            CHECK(text != nullptr && std::strstr(text, "Three") != nullptr);
        }
    }
    lv_obj_delete(dd);
    pump(100);
}

/*
 * Smoke test: every built-in screen builds, runs its timers (including the
 * 500 ms layout-lint timer), and is torn down by the next screen. Repeated
 * twice so a stale pointer from the previous build would surface.
 */
static void test_every_screen_builds_and_rebuilds() {
    UiTheme theme{};
    for (int pass = 0; pass < 2; ++pass) {
        for (int id = 0; id < SCREEN_COUNT; ++id) {
            launch_screen(id, kDpi, theme);
            pump(700);
            lv_obj_update_layout(lv_screen_active());
            pump(100);
        }
    }
}

/*
 * The layout lint must return a well-formed report and find no issues on the
 * dashboard, which is the screen CI also asserts on a device.
 */
static void test_layout_report_is_well_formed() {
    build_home();
    lv_obj_update_layout(lv_screen_active());

    UiLayoutIssue issues[32];
    const int count = ui_layout_check(lv_screen_active(), issues, 32);
    for (int i = 0; i < count && i < 32; ++i) {
        std::fprintf(stderr, "layout issue type=%d %s (parent=%s child=%s)\n",
                     issues[i].type,
                     issues[i].what ? issues[i].what : "?",
                     issues[i].parent_class ? issues[i].parent_class : "?",
                     issues[i].child_class ? issues[i].child_class : "?");
    }
    CHECK(count == 0);

    char buf[2048];
    ui_layout_report_json(lv_screen_active(), buf, sizeof(buf));
    CHECK(std::strncmp(buf, "{\"issues\":[", 11) == 0);
    const size_t len = std::strlen(buf);
    CHECK(len >= 2 && buf[len - 2] == ']' && buf[len - 1] == '}');
}

/*
 * Mirrors the dynamic walk's showcase sequence: open a tile window, animate it,
 * rebuild the showcase while it is open, leave, and repeat. The tracked
 * allocator turns any dangling LVGL object into a deterministic failure.
 */
static void test_showcase_window_rebuild_stress() {
    UiTheme theme{};
    launch_screen(SCREEN_SHOWCASE, kDpi, theme);
    pump(200);
    CHECK(check_tree(lv_screen_active()) == 0);

    lv_obj_t* tile = find_tile(lv_screen_active());
    CHECK(tile != nullptr);
    if (!tile) { dump_tree(lv_screen_active()); return; }

    tap(tile);   /* creates and opens the window */
    for (int i = 0; i < 40; ++i) {
        pump(16);
        lvgl_anim::Engine::instance().tick(0.016f);
    }
    CHECK(check_tree(lv_screen_active()) == 0);

    /* Re-entering the showcase rebuilds the screen while the window is open. */
    launch_screen(SCREEN_SHOWCASE, kDpi, theme);
    pump(700);
    CHECK(check_tree(lv_screen_active()) == 0);

    /* Leaving it must release the window and its springs. */
    launch_screen(SCREEN_HOME, kDpi, theme);
    pump(700);
    CHECK(check_tree(lv_screen_active()) == 0);

    /* Same again, leaving the showcase while the window is still animating. */
    launch_screen(SCREEN_SHOWCASE, kDpi, theme);
    pump(200);
    lv_obj_t* tile2 = find_tile(lv_screen_active());
    if (tile2) tap(tile2);
    for (int i = 0; i < 20; ++i) {
        pump(16);
        lvgl_anim::Engine::instance().tick(0.016f);
    }
    launch_screen(SCREEN_HOME, kDpi, theme);
    pump(700);
    CHECK(check_tree(lv_screen_active()) == 0);
}

/*
 * A surface size change deletes and recreates the display, which deletes the
 * screen the lint timer was scheduled for. The timer must not hold that
 * pointer: it re-reads the active screen when it fires.
 */
static void test_lint_timer_survives_display_rebuild() {
    UiTheme theme{};
    launch_screen(SCREEN_HOME, kDpi, theme);
    pump(50);   /* the 500 ms lint timer is still pending */

    lv_display_t* old = lv_display_get_default();
    lv_display_delete(old);

    lv_display_t* disp = lv_display_create(kWidth, kHeight);
    lv_display_set_buffers(disp, g_draw_buf, nullptr, sizeof(g_draw_buf),
                           LV_DISPLAY_RENDER_MODE_PARTIAL);
    lv_display_set_flush_cb(disp, flush_cb);
    lv_display_set_dpi(disp, kDpi);

    pump(600);   /* before the fix this walked the deleted screen */
}

static int g_dialog_actions = 0;

static void dialog_action_cb(int action, void* /*user_data*/) {
    g_dialog_actions += action;
}

/*
 * Regression: the dialog card is decorative, so a tap on its body used to fall
 * through to the scrim and dismiss the dialog. Tapping the scrim itself must
 * still dismiss it.
 */
static void test_dialog_body_tap_does_not_dismiss() {
    build_home();
    g_dialog_actions = 0;
    lv_obj_t* scrim = ui_make_dialog(lv_screen_active(), "Title", "Message",
                                    nullptr, 0, dialog_action_cb, nullptr);
    CHECK(scrim != nullptr);
    if (!scrim) return;
    lv_obj_update_layout(lv_screen_active());

    lv_obj_t* card = lv_obj_get_child(scrim, 0);
    CHECK(card != nullptr);
    if (card) tap(card);
    CHECK(lvgl_test_is_live(scrim));
    CHECK(g_dialog_actions == 0);

    /* A tap on the scrim outside the card still closes it (action 0). */
    lv_area_t area;
    lv_obj_get_coords(scrim, &area);
    g_input_point.x = area.x1 + 4;
    g_input_point.y = area.y1 + 4;
    g_input_state = LV_INDEV_STATE_PRESSED;
    pump(50);
    g_input_state = LV_INDEV_STATE_RELEASED;
    pump(50);
    CHECK(!lvgl_test_is_live(scrim));
    CHECK(g_dialog_actions == 0);
}

/* Collects live objects of a class under root, in tree order. */
static void collect_type(lv_obj_t* root, const lv_obj_class_t* cls,
                         std::vector<lv_obj_t*>& out) {
    const uint32_t count = lv_obj_get_child_count(root);
    for (uint32_t i = 0; i < count; ++i) {
        lv_obj_t* child = lv_obj_get_child(root, i);
        if (!child) continue;
        if (lv_obj_check_type(child, cls)) out.push_back(child);
        collect_type(child, cls, out);
    }
}

/* Counts live objects of a class under root. */
static int count_type(lv_obj_t* root, const lv_obj_class_t* cls) {
    int n = 0;
    const uint32_t count = lv_obj_get_child_count(root);
    for (uint32_t i = 0; i < count; ++i) {
        lv_obj_t* child = lv_obj_get_child(root, i);
        if (!child) continue;
        if (lv_obj_check_type(child, cls)) ++n;
        n += count_type(child, cls);
    }
    return n;
}

/*
 * App-screen drawing shapes: every shape type builds, rebuilds and tears down
 * cleanly, and the per-screen drawing resource pool is released on rebuild.
 * The tracked allocator turns a leaked gradient descriptor, polygon buffer or
 * line point array into a failure at lv_deinit().
 */
static void test_app_screen_drawing_shapes() {
    static const char* kJson =
        "[{\"id\":\"face\",\"t\":\"canvas\",\"w\":340,\"h\":340,\"children\":["
        "{\"id\":\"dial\",\"t\":\"circle\",\"cx\":170,\"cy\":170,\"r\":160,"
        "\"fill\":{\"k\":\"radial\",\"a\":9420650,\"b\":4877098,\"cx\":170,\"cy\":140,\"r\":200}},"
        "{\"id\":\"ring\",\"t\":\"circle\",\"cx\":170,\"cy\":170,\"r\":156,\"stroke\":16777215,\"sw\":2},"
        "{\"id\":\"box\",\"t\":\"rect\",\"x\":150,\"y\":150,\"w\":40,\"h\":14,\"radius\":3,"
        "\"fill\":{\"k\":\"linear\",\"a\":16777215,\"b\":9079434,\"x1\":150,\"y1\":150,\"x2\":190,\"y2\":150}},"
        "{\"id\":\"tick\",\"t\":\"line\",\"x1\":170,\"y1\":20,\"x2\":170,\"y2\":34,\"sw\":2,\"c\":0,"
        "\"rot\":30,\"px\":170,\"py\":170},"
        "{\"id\":\"pr\",\"t\":\"arcshape\",\"cx\":170,\"cy\":90,\"r\":30,\"start\":200,\"sweep\":140,"
        "\"sw\":5,\"c\":12000000,\"rounded\":true},"
        "{\"id\":\"hand\",\"t\":\"polygon\",\"points\":[170,60,176,170,170,182,164,170],"
        "\"fill\":{\"k\":\"solid\",\"a\":0},\"rot\":90,\"px\":170,\"py\":170},"
        "{\"id\":\"num\",\"t\":\"text\",\"text\":\"XII\",\"x\":150,\"y\":10,\"size\":24,\"c\":0,"
        "\"align\":\"center\",\"box\":40}"
        "]}]";

    UiTheme theme{};
    ui_register_app_screen(1000, "", false, false, kJson);

    for (int pass = 0; pass < 2; ++pass) {
        launch_screen(1000, kDpi, theme);
        pump(700);
        lv_obj_update_layout(lv_screen_active());
        pump(100);
        CHECK(check_tree(lv_screen_active()) == 0);

        /* The polygon and the arc are rasterised into canvases, the tick is a
         * real lv_line. A missing shape means the builder silently dropped it. */
        CHECK(count_type(lv_screen_active(), &lv_canvas_class) == 2);
        CHECK(count_type(lv_screen_active(), &lv_line_class) == 1);

        /* Driving a rotation through the update path must not disturb the tree. */
        ui_update_node(1000, "hand", "{\"rot\":180}");
        ui_update_node(1000, "tick", "{\"rot\":90,\"scale\":1.5}");
        pump(100);
        CHECK(check_tree(lv_screen_active()) == 0);
    }
    ui_reset_app_screen();
}

/*
 * A polygon's gradient is authored in canvas dp but rasterised in buffer
 * pixels. When the two were mixed up, a shape far from the canvas origin
 * clamped to one end of its gradient: the bottom VI rendered flat white while
 * the top XII looked correct, and every hand rendered uniformly light.
 */
static void test_polygon_gradient_is_resolved_in_shape_space() {
    static const char* kJson =
        "[{\"t\":\"canvas\",\"w\":340,\"h\":340,\"children\":["
        "{\"t\":\"polygon\",\"points\":[10,10,40,10,40,60,10,60],"
        "\"fill\":{\"k\":\"linear\",\"a\":16777215,\"b\":0,\"x1\":10,\"y1\":10,\"x2\":10,\"y2\":60}},"
        "{\"t\":\"polygon\",\"points\":[200,200,230,200,230,250,200,250],"
        "\"fill\":{\"k\":\"linear\",\"a\":16777215,\"b\":0,\"x1\":200,\"y1\":200,\"x2\":200,\"y2\":250}}"
        "]}]";

    UiTheme theme{};
    ui_register_app_screen(1000, "", false, false, kJson);
    launch_screen(1000, kDpi, theme);
    pump(700);
    lv_obj_update_layout(lv_screen_active());
    pump(100);

    std::vector<lv_obj_t*> canvases;
    collect_type(lv_screen_active(), &lv_canvas_class, canvases);
    CHECK(canvases.size() == 2);

    for (lv_obj_t* canvas : canvases) {
        lv_draw_buf_t* buf = lv_canvas_get_draw_buf(canvas);
        CHECK(buf != nullptr);
        if (!buf) continue;
        const int w = static_cast<int>(buf->header.w);
        const int h = static_cast<int>(buf->header.h);
        CHECK(w > 4 && h > 4);
        if (w <= 4 || h <= 4) continue;

        const lv_color32_t top = lv_canvas_get_px(canvas, w / 2, 1);
        const lv_color32_t bottom = lv_canvas_get_px(canvas, w / 2, h - 2);

        /* The gradient must vary across the shape... */
        CHECK(top.red != bottom.red);
        /* ...and the shape far from the canvas origin must not clamp to the
         * light end, which is what the bug did. */
        CHECK(top.red > bottom.red);
    }
    ui_reset_app_screen();
}

/*
 * A full-bleed screen has no chrome, and its text must wrap at the screen edge
 * instead of running past it. On a 640x960@240dpi phone the first glyph of a
 * long label was clipped by the screen edge; the cap is the regression guard.
 */
static void test_full_bleed_caps_text_width() {
    static const char* kJson =
        "[{\"t\":\"column\",\"gap\":8,\"pad\":0,\"children\":["
        "{\"t\":\"label\",\"size\":15,"
        "\"text\":\"A deliberately long full-bleed sentence that must wrap "
        "at the screen edge on a narrow phone and never run past it.\"}"
        "]}]";

    UiTheme theme{};
    ui_register_app_screen(1001, "", false, true, kJson);
    launch_screen(1001, kDpi, theme);
    pump(300);
    lv_obj_update_layout(lv_screen_active());

    lv_obj_t* screen = lv_screen_active();
    CHECK(lv_obj_get_child_count(screen) >= 1);
    if (lv_obj_get_child_count(screen) < 1) {
        ui_reset_app_screen();
        return;
    }

    const int max_w = LV_HOR_RES - 2 * ui_dpx(16, kDpi);
    lv_obj_t* column = lv_obj_get_child(screen, 0);
    CHECK(column != nullptr);
    if (column == nullptr) {
        ui_reset_app_screen();
        return;
    }
    /* The root container is capped at the screen width minus the gutter... */
    CHECK(lv_obj_get_width(column) <= max_w);
    CHECK(lv_obj_get_width(column) > 0);
    /* ...and the label inside wraps to that width, so no text can escape. */
    CHECK(lv_obj_get_child_count(column) >= 1);
    if (lv_obj_get_child_count(column) >= 1) {
        const int w = lv_obj_get_width(lv_obj_get_child(column, 0));
        CHECK(w <= max_w);
        CHECK(w > 0);
    }
    ui_reset_app_screen();
}

/*
 * The layout lint runs on one size per build, and the app screens go through
 * the same builders. Two 240 dpi defects shipped anyway - a schematic chip's
 * second line was clipped and a full-bleed text column ran past the screen
 * edge - because a 640x960@240dpi panel is a different layout problem from the
 * 1080x2392@480dpi reference device. This builds the busiest screens across a
 * size/density matrix and fails on any lint issue.
 *
 * The sidebar check is separate: the blank tail after the last demo row is a
 * scroll-range defect, which the lint cannot see because nothing overlaps.
 */
/* ---- Native timelines over canvas groups --------------------------------- */

/* The host harness records ui_emit_event() calls; the production port forwards
 * them to Kotlin instead. */
namespace lvgl_android {
extern std::vector<std::string> g_uiEvents;
} /* namespace lvgl_android */

/* A canvas with two animatable groups and one hidden group. g1 is built at
 * scale 1.5 and rotation 10 deg, so a timeline has to multiply the built scale,
 * not replace it. */
static const char* kTimelineJson =
    "[{\"t\":\"canvas\",\"w\":300,\"h\":200,\"children\":["
    "{\"id\":\"g1\",\"t\":\"group\",\"x\":10,\"y\":20,\"w\":60,\"h\":60,\"px\":30,\"py\":30,"
    "\"rot\":10,\"scale\":1.5,\"opa\":255,\"children\":["
    "{\"t\":\"rect\",\"x\":0,\"y\":0,\"w\":60,\"h\":60,\"radius\":8,"
    "\"fill\":{\"k\":\"solid\",\"a\":16777215}}]},"
    "{\"id\":\"g2\",\"t\":\"group\",\"x\":100,\"y\":20,\"w\":60,\"h\":60,\"children\":["
    "{\"t\":\"rect\",\"x\":0,\"y\":0,\"w\":60,\"h\":60,\"radius\":8,"
    "\"fill\":{\"k\":\"solid\",\"a\":0}}]},"
    "{\"id\":\"flag\",\"t\":\"group\",\"x\":200,\"y\":20,\"w\":20,\"h\":20,\"visible\":false,"
    "\"children\":[]}"
    "]}]";

/* x 0..40 over the first 100 ms, then opacity 255..0 over the next 100 ms. */
static const char* kTimelineA =
    "{\"tag\":\"roll\",\"duration\":200,\"tracks\":["
    "{\"node\":\"g1\",\"prop\":\"x\",\"from\":0,\"to\":40,\"start\":0,\"dur\":100,\"ease\":\"linear\"},"
    "{\"node\":\"g1\",\"prop\":\"opa\",\"from\":255,\"to\":0,\"start\":100,\"dur\":100,\"ease\":\"linear\"}"
    "]}";

/* A longer timeline on a different node, used for the replacement test. */
static const char* kTimelineB =
    "{\"tag\":\"b\",\"duration\":300,\"tracks\":["
    "{\"node\":\"g2\",\"prop\":\"y\",\"from\":0,\"to\":10,\"start\":0,\"dur\":300,\"ease\":\"linear\"}"
    "]}";

static int timeline_px(float dp) {
    return static_cast<int>(std::lround(dp * static_cast<float>(kDpi) / 160.0f));
}

static int count_event(const std::string& e) {
    int n = 0;
    for (const auto& ev : g_uiEvents) {
        if (ev == e) ++n;
    }
    return n;
}

static void test_timeline_final_frame_and_completion() {
    UiTheme theme{};
    ui_register_app_screen(1000, "", false, false, kTimelineJson);
    g_uiEvents.clear();
    launch_screen(1000, kDpi, theme);
    pump(300);
    lv_obj_update_layout(lv_screen_active());
    pump(50);

    lv_obj_t* g1 = ui_test_node("g1");
    CHECK(g1 != nullptr);
    if (!g1) {
        ui_reset_app_screen();
        return;
    }
    const int base_x = lv_obj_get_x(g1);
    CHECK(base_x == timeline_px(10));

    ui_play_timeline(1000, kTimelineA);
    pump(20);
    CHECK(g_uiEvents.empty());
    CHECK(lv_obj_get_x(g1) > base_x);

    pump(400);
    /* The final frame is applied exactly: the hand must land on its end value
     * even if a timer tick overran the duration. */
    CHECK(lv_obj_get_x(g1) == base_x + timeline_px(40));
    CHECK(lv_obj_get_style_opa(g1, LV_PART_MAIN) == 0);
    /* Completion exactly once, tagged, on the screen that played it. */
    CHECK(count_event("1000|roll|animEnd|0") == 1);
    CHECK(g_uiEvents.size() == 1);

    pump(500);
    CHECK(g_uiEvents.size() == 1);

    ui_reset_app_screen();
    g_uiEvents.clear();
}

static void test_timeline_visibility_and_zero_duration() {
    static const char* kJson =
        "{\"tag\":\"vis\",\"duration\":200,\"tracks\":["
        "{\"node\":\"flag\",\"prop\":\"vis\",\"from\":0,\"to\":1,\"start\":100,\"dur\":0},"
        "{\"node\":\"g2\",\"prop\":\"scale\",\"from\":1,\"to\":2,\"start\":0,\"dur\":0,\"ease\":\"linear\"}"
        "]}";

    UiTheme theme{};
    ui_register_app_screen(1000, "", false, false, kTimelineJson);
    g_uiEvents.clear();
    launch_screen(1000, kDpi, theme);
    pump(300);
    lv_obj_t* flag = ui_test_node("flag");
    lv_obj_t* g2 = ui_test_node("g2");
    CHECK(flag != nullptr);
    CHECK(g2 != nullptr);
    if (!flag || !g2) {
        ui_reset_app_screen();
        return;
    }
    CHECK(lv_obj_is_hidden(flag));

    ui_play_timeline(1000, kJson);
    pump(20);
    /* A zero-duration track applies at once, but a discrete track waits for its
     * start time. The outer groups are rendered from a baked snapshot image, so
     * their transform lives on the lv_image widget. [BC-055] */
    CHECK(lv_image_get_scale(g2) == 512);
    CHECK(lv_obj_is_hidden(flag));

    pump(150);
    CHECK(!lv_obj_is_hidden(flag));
    pump(200);
    CHECK(count_event("1000|vis|animEnd|0") == 1);
    /* The final frame is applied with the exact end value, visibility included. */
    CHECK(!lv_obj_is_hidden(flag));
    CHECK(lv_image_get_scale(g2) == 512);

    ui_reset_app_screen();
    g_uiEvents.clear();
}

static void test_timeline_cancel_replace_and_reset() {
    UiTheme theme{};
    ui_register_app_screen(1000, "", false, false, kTimelineJson);
    g_uiEvents.clear();
    launch_screen(1000, kDpi, theme);
    pump(300);
    lv_obj_t* g1 = ui_test_node("g1");
    CHECK(g1 != nullptr);
    if (!g1) {
        ui_reset_app_screen();
        return;
    }
    const int base_x = lv_obj_get_x(g1);

    /* Replacing a running timeline cancels the first and notifies for it. */
    ui_play_timeline(1000, kTimelineA);
    pump(50);
    ui_play_timeline(1000, kTimelineB);
    CHECK(count_event("1000|roll|animCancel|0") == 1);
    CHECK(count_event("1000|roll|animEnd|0") == 0);
    pump(600);
    CHECK(count_event("1000|b|animEnd|0") == 1);
    CHECK(count_event("1000|roll|animEnd|0") == 0);

    /* Explicit cancellation is reported once and never completed later. */
    g_uiEvents.clear();
    ui_play_timeline(1000, kTimelineA);
    pump(50);
    ui_cancel_timelines(1000);
    CHECK(count_event("1000|roll|animCancel|0") == 1);
    pump(600);
    CHECK(count_event("1000|roll|animEnd|0") == 0);

    /* A timeline for a screen that is not built is a no-op: it must not touch
     * this screen's nodes and must not emit anything. A cancelled timeline
     * leaves the node where it stopped; only a new play or a rebuild resets it. */
    const int stopped_x = lv_obj_get_x(g1);
    g_uiEvents.clear();
    ui_play_timeline(1001, kTimelineA);
    pump(400);
    CHECK(g_uiEvents.empty());
    CHECK(lv_obj_get_x(g1) == stopped_x);

    /* Rebuilding the screen cancels silently (no stale event for a screen that
     * is going away) and puts every group back at its built pose. */
    g_uiEvents.clear();
    ui_play_timeline(1000, kTimelineA);
    pump(50);
    launch_screen(1000, kDpi, theme);
    pump(150);
    CHECK(g_uiEvents.empty());
    lv_obj_t* rebuilt = ui_test_node("g1");
    CHECK(rebuilt != nullptr);
    if (rebuilt) {
        CHECK(lv_obj_get_x(rebuilt) == timeline_px(10));
        CHECK(lv_obj_get_y(rebuilt) == timeline_px(20));
        CHECK(lv_image_get_scale(rebuilt) == 384);
        CHECK(lv_image_get_rotation(rebuilt) == 100);
        CHECK(lv_obj_get_style_opa(rebuilt, LV_PART_MAIN) == 255);
        lv_point_t pv{};
        lv_image_get_pivot(rebuilt, &pv);
        CHECK(pv.x == timeline_px(30));
        CHECK(pv.y == timeline_px(30));
    }
    pump(500);
    CHECK(g_uiEvents.empty());

    ui_reset_app_screen();
    g_uiEvents.clear();
}

static void test_timeline_reduced_motion_lands_immediately() {
    UiTheme theme{};
    ui_register_app_screen(1000, "", false, false, kTimelineJson);
    g_uiEvents.clear();
    launch_screen(1000, kDpi, theme);
    pump(300);
    lv_obj_t* g1 = ui_test_node("g1");
    CHECK(g1 != nullptr);
    if (!g1) {
        ui_reset_app_screen();
        return;
    }
    const int base_x = lv_obj_get_x(g1);
    const lvgl_anim::MotionConfig saved = lvgl_anim::motion_config();

    lvgl_anim::MotionConfig off = saved;
    off.animator_scale = 0.f;
    lvgl_anim::set_motion_config(off);

    ui_play_timeline(1000, kTimelineA);
    lv_obj_update_layout(lv_screen_active());
    /* No intermediate frames: the end pose and one completion event, right away. */
    CHECK(lv_obj_get_x(g1) == base_x + timeline_px(40));
    CHECK(lv_obj_get_style_opa(g1, LV_PART_MAIN) == 0);
    CHECK(count_event("1000|roll|animEnd|0") == 1);
    pump(800);
    CHECK(count_event("1000|roll|animEnd|0") == 1);

    lvgl_anim::set_motion_config(saved);
    ui_reset_app_screen();
    g_uiEvents.clear();
}

/* A nested face that only toggles visibility is re-baked into the parent's
 * cached snapshot; a transform track on the nested group falls back to the
 * live layer tree. [BC-055] */
static uint32_t baked_pixel(lv_obj_t* img, int x, int y) {
    const lv_draw_buf_t* buf = static_cast<const lv_draw_buf_t*>(lv_image_get_src(img));
    if (!buf || !buf->data) return 0;
    if (x < 0 || y < 0 || x >= static_cast<int>(buf->header.w) ||
        y >= static_cast<int>(buf->header.h)) return 0;
    const uint8_t* px = buf->data + static_cast<size_t>(y) * buf->header.stride +
                        static_cast<size_t>(x) * 4;
    return static_cast<uint32_t>(px[0]) | (static_cast<uint32_t>(px[1]) << 8) |
           (static_cast<uint32_t>(px[2]) << 16) | (static_cast<uint32_t>(px[3]) << 24);
}

static void test_timeline_baked_groups_and_fallback() {
    static const char* kJson =
        "[{\"t\":\"canvas\",\"w\":300,\"h\":200,\"children\":["
        "{\"id\":\"die\",\"t\":\"group\",\"x\":10,\"y\":10,\"w\":60,\"h\":60,\"children\":["
        "{\"t\":\"rect\",\"x\":0,\"y\":0,\"w\":60,\"h\":60,\"radius\":8,"
        "\"fill\":{\"k\":\"solid\",\"a\":16777215}},"
        "{\"id\":\"face\",\"t\":\"group\",\"x\":20,\"y\":20,\"w\":20,\"h\":20,\"visible\":false,"
        "\"children\":[{\"t\":\"rect\",\"x\":0,\"y\":0,\"w\":20,\"h\":20,\"radius\":0,"
        "\"fill\":{\"k\":\"solid\",\"a\":16711680}}]}]}]}]";
    static const char* kVisAndMove =
        "{\"tag\":\"vis\",\"duration\":100,\"tracks\":["
        "{\"node\":\"face\",\"prop\":\"vis\",\"from\":0,\"to\":1,\"start\":0,\"dur\":0},"
        "{\"node\":\"die\",\"prop\":\"x\",\"from\":0,\"to\":10,\"start\":0,\"dur\":100,\"ease\":\"linear\"}"
        "]}";
    static const char* kNestedTransform =
        "{\"tag\":\"live\",\"duration\":150,\"tracks\":["
        "{\"node\":\"die\",\"prop\":\"rot\",\"from\":0,\"to\":45,\"start\":0,\"dur\":150,\"ease\":\"linear\"},"
        "{\"node\":\"face\",\"prop\":\"x\",\"from\":0,\"to\":12,\"start\":0,\"dur\":150,\"ease\":\"linear\"}"
        "]}";

    UiTheme theme{};
    ui_register_app_screen(1000, "", false, false, kJson);
    g_uiEvents.clear();
    launch_screen(1000, kDpi, theme);
    pump(300);
    lv_obj_update_layout(lv_screen_active());
    pump(50);

    lv_obj_t* die = ui_test_node("die");
    lv_obj_t* die_src = ui_test_source_node("die");
    lv_obj_t* face_src = ui_test_source_node("face");
    CHECK(die != nullptr);
    CHECK(die_src != nullptr);
    CHECK(face_src != nullptr);
    if (!die || !die_src || !face_src) {
        ui_reset_app_screen();
        g_uiEvents.clear();
        return;
    }
    /* The root is rendered by a baked image; its live tree is in a wrapper. */
    CHECK(die != die_src);
    CHECK(lv_obj_get_parent(die_src) != lv_obj_get_parent(die));
    CHECK(lv_obj_is_hidden(face_src));

    const int base_x = lv_obj_get_x(die);
    CHECK(base_x == timeline_px(10));
    const int box_w = lv_image_get_src_width(die);
    const int box_h = lv_image_get_src_height(die);
    CHECK(box_w == timeline_px(60));
    CHECK(box_h == timeline_px(60));
    const int cx = box_w / 2;
    const int cy = box_h / 2;
    const uint32_t body_px = baked_pixel(die, cx, cy);
    CHECK((body_px >> 24) != 0);
    CHECK((body_px & 0x00FFFFFFu) == 0x00FFFFFFu);

    /* Flipping the nested face dirties the cache and the next apply re-bakes
     * the root's snapshot, so the pixel changes at the centre. */
    ui_play_timeline(1000, kVisAndMove);
    pump(20);
    CHECK(!lv_obj_is_hidden(face_src));
    CHECK(lv_obj_get_x(die) > base_x);
    const uint32_t face_px = baked_pixel(die, cx, cy);
    CHECK((face_px >> 24) != 0);
    CHECK(face_px != body_px);
    pump(300);
    CHECK(count_event("1000|vis|animEnd|0") == 1);
    CHECK(lv_obj_get_x(die) == base_x + timeline_px(10));

    /* A transform track on the nested group cannot be baked; the root falls
     * back to the live style-transform path for that timeline. */
    g_uiEvents.clear();
    ui_play_timeline(1000, kNestedTransform);
    CHECK(ui_test_node("die") == ui_test_source_node("die"));
    pump(75);
    CHECK(lv_obj_get_style_transform_rotation(die_src, LV_PART_MAIN) > 0);
    CHECK(lv_obj_get_x(face_src) > timeline_px(20));
    pump(300);
    CHECK(count_event("1000|live|animEnd|0") == 1);
    CHECK(check_tree(lv_screen_active()) == 0);

    ui_reset_app_screen();
    g_uiEvents.clear();
}

static void test_group_geometry_and_lint() {
    static const char* kJson =
        "[{\"id\":\"outer\",\"t\":\"canvas\",\"w\":240,\"h\":160,\"children\":["
        "{\"id\":\"g1\",\"t\":\"group\",\"x\":10,\"y\":10,\"w\":80,\"h\":80,\"px\":40,\"py\":40,"
        "\"scale\":1.5,\"children\":["
        "{\"id\":\"inner\",\"t\":\"group\",\"x\":4,\"y\":4,\"w\":40,\"h\":40,\"children\":["
        "{\"t\":\"rect\",\"x\":0,\"y\":0,\"w\":40,\"h\":40,\"radius\":6,"
        "\"fill\":{\"k\":\"solid\",\"a\":16777215}}]},"
        "{\"t\":\"circle\",\"cx\":60,\"cy\":60,\"r\":12,\"fill\":{\"k\":\"solid\",\"a\":0}}]}]}]";

    UiTheme theme{};
    ui_register_app_screen(1000, "", false, false, kJson);
    g_uiEvents.clear();
    launch_screen(1000, kDpi, theme);
    pump(300);
    lv_obj_update_layout(lv_screen_active());
    pump(50);

    lv_obj_t* g1 = ui_test_source_node("g1");
    lv_obj_t* inner = ui_test_source_node("inner");
    lv_obj_t* g1_img = ui_test_node("g1");
    CHECK(g1 != nullptr);
    CHECK(inner != nullptr);
    CHECK(g1_img != nullptr);
    if (!g1 || !inner || !g1_img) {
        ui_reset_app_screen();
        return;
    }
    CHECK(lv_obj_get_x(g1) == timeline_px(10));
    CHECK(lv_obj_get_y(g1) == timeline_px(10));
    CHECK(lv_obj_get_width(g1) == timeline_px(80));
    /* The pivot is group-local and therefore inside the layer. */
    CHECK(lv_obj_get_style_transform_pivot_x(g1, LV_PART_MAIN) == timeline_px(40));
    /* The live source keeps its built pose; the baked image carries it. */
    CHECK(lv_obj_get_style_transform_scale_x(g1, LV_PART_MAIN) == 256);
    CHECK(g1_img != g1);
    CHECK(lv_image_get_scale(g1_img) == 384);
    lv_point_t pv{};
    lv_image_get_pivot(g1_img, &pv);
    CHECK(pv.x == timeline_px(40));
    CHECK(pv.y == timeline_px(40));
    /* Nested groups are real children of the outer group. */
    CHECK(lv_obj_get_parent(inner) == g1);
    /* Groups are decorative: a group must never swallow a tap from an ancestor. */
    CHECK(!lv_obj_is_clickable(g1));
    CHECK(!lv_obj_is_clickable(inner));
    /* The group layer does not clip its children. */
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wdeprecated-declarations"
    CHECK(lv_obj_has_flag(g1, LV_OBJ_FLAG_OVERFLOW_VISIBLE));
#pragma GCC diagnostic pop
    CHECK(check_tree(lv_screen_active()) == 0);

    UiLayoutIssue issues[32];
    const int n = ui_layout_check(lv_screen_active(), issues, 32);
    if (n > 0) {
        std::fprintf(stderr, "GROUP layout: %d issue(s), first %s\n", n,
                     issues[0].what ? issues[0].what : "?");
    }
    CHECK(n == 0);

    ui_reset_app_screen();
}

static uint8_t g_matrix_buf[1600 * 40 * 4];

/* Dev-only tree dump (LVGL_DUMP_TREE=1): coords, size, content width and child
 * count per node, shallow enough to read and deep enough to reach a row. */
static void dump_tree(lv_obj_t* obj, int depth, int max_depth) {
    if (!obj || depth > max_depth) return;
    lv_area_t coords;
    lv_obj_get_coords(obj, &coords);
    std::fprintf(stderr,
                 "%*sobj %p pos %d,%d size %dx%d content_w %d children %u\n",
                 depth * 2, "", static_cast<void*>(obj),
                 coords.x1, coords.y1, lv_obj_get_width(obj), lv_obj_get_height(obj),
                 lv_obj_get_content_width(obj), lv_obj_get_child_count(obj));
    const uint32_t n = lv_obj_get_child_count(obj);
    for (uint32_t i = 0; i < n; ++i) dump_tree(lv_obj_get_child(obj, i), depth + 1, max_depth);
}

static void set_display_size(int w, int h, int dpi) {
    lv_display_t* disp = lv_display_get_default();
    if (!disp) return;
    lv_display_set_resolution(disp, w, h);
    lv_display_set_dpi(disp, dpi);
    lv_display_set_buffers(disp, g_matrix_buf, nullptr, sizeof(g_matrix_buf),
                           LV_DISPLAY_RENDER_MODE_PARTIAL);
}

static void test_layout_matrix() {
    struct Case { int w; int h; int dpi; const char* name; };
    static const Case kCases[] = {
        { 640, 960, 240, "640x960@240" },
        { 1080, 2392, 480, "1080x2392@480" },
        { 1440, 3200, 560, "1440x3200@560" },
        { 1280, 800, 240, "1280x800@240 landscape" },
    };

    /* The two app-screen shapes that produced real defects: a fixed-size
     * drawing (canvas + shapes) and a text-only full-bleed column. */
    static const char* kDrawingJson =
        "[{\"t\":\"canvas\",\"w\":320,\"h\":320,\"children\":["
        "{\"t\":\"circle\",\"cx\":160,\"cy\":160,\"r\":150,"
        "\"fill\":{\"k\":\"radial\",\"a\":16777215,\"b\":0,\"cx\":160,\"cy\":120,\"r\":150}},"
        "{\"t\":\"polygon\",\"points\":[160,40,166,160,160,172,154,160],"
        "\"fill\":{\"k\":\"linear\",\"a\":16777215,\"b\":8355712,\"x1\":160,\"y1\":40,\"x2\":160,\"y2\":172},"
        "\"px\":160,\"py\":160},"
        "{\"t\":\"arcshape\",\"cx\":160,\"cy\":160,\"r\":110,\"start\":200,\"sweep\":140,"
        "\"sw\":6,\"c\":16777215,\"rounded\":true},"
        "{\"t\":\"text\",\"text\":\"12\",\"x\":130,\"y\":200,\"size\":24,"
        "\"c\":16777215,\"align\":\"center\",\"box\":60}"
        "]}]";
    static const char* kFullBleedJson =
        "[{\"t\":\"column\",\"gap\":8,\"pad\":0,\"children\":["
        "{\"t\":\"label\",\"size\":15,"
        "\"text\":\"A long full-bleed sentence that must wrap at the screen edge on every size and never run past it.\"}"
        "]}]";

    UiTheme theme{};
    ui_register_app_screen(1000, "Drawing", true, true, kDrawingJson);
    ui_register_app_screen(1001, "Full bleed", true, true, kFullBleedJson);

    static const int kIds[] = { SCREEN_HOME, SCREEN_WIDGET, SCREEN_LAYOUT,
                                SCREEN_SHOWCASE, 1000, 1001 };
    for (const Case& c : kCases) {
        set_display_size(c.w, c.h, c.dpi);
        for (int id : kIds) {
            launch_screen(id, c.dpi, theme);
            pump(300);
            lv_obj_update_layout(lv_screen_active());
            pump(100);

            /* Dev dump: identify the container whose percentage-width rows
             * overflow it (only while diagnosing the landscape case). */
            if (std::getenv("LVGL_DUMP_TREE")) {
                std::fprintf(stderr, "TREE %s screen %d\n", c.name, id);
                dump_tree(lv_screen_active(), 0, 5);
            }

            UiLayoutIssue issues[32];
            const int n = ui_layout_check(lv_screen_active(), issues, 32);
            if (n > 0) {
                std::fprintf(stderr, "LAYOUT %s screen %d: %d issue(s)\n", c.name, id, n);
                for (int i = 0; i < n && i < 4; ++i) {
                    std::fprintf(stderr,
                                 "  %s: %s (child %s in %s) rect %d,%d-%d,%d"
                                 " parent %d,%d-%d,%d\n",
                                 i == 0 ? "first" : "next",
                                 issues[i].what ? issues[i].what : "?",
                                 issues[i].child_class ? issues[i].child_class : "?",
                                 issues[i].parent_class ? issues[i].parent_class : "?",
                                 issues[i].x1, issues[i].y1, issues[i].x2, issues[i].y2,
                                 issues[i].px1, issues[i].py1, issues[i].px2, issues[i].py2);
                }
            }
            CHECK(n == 0);
        }

        /* Sidebar: scrolling to the end must leave no blank tail below the
         * last panel beyond the deliberate FAB clearance. The sidebar pads its
         * bottom by the FAB inset so the floating button never covers the last
         * demo row, so the expected gap is exactly that pad - a larger gap
         * means the scroll range ends before the content. */
        launch_screen(SCREEN_HOME, c.dpi, theme);
        pump(300);
        lv_obj_t* sidebar = ui_home_sidebar();
        CHECK(sidebar != nullptr);
        if (sidebar) {
            lv_obj_update_layout(sidebar);
            const int max_scroll = lv_obj_get_scroll_bottom(sidebar);
            if (max_scroll > 0) {
                lv_obj_scroll_to_y(sidebar, max_scroll, LV_ANIM_OFF);
                pump(50);
                lv_obj_update_layout(sidebar);
                const uint32_t count = lv_obj_get_child_count(sidebar);
                if (count > 0) {
                    lv_obj_t* last = lv_obj_get_child(sidebar, count - 1);
                    lv_area_t a;
                    lv_area_t s;
                    lv_obj_get_coords(last, &a);
                    lv_obj_get_coords(sidebar, &s);
                    /* The sidebar's own bottom padding is the FAB clearance;
                     * reading it back keeps the assertion in sync with it. */
                    const int fab_clearance =
                        lv_obj_get_style_pad_bottom(sidebar, LV_PART_MAIN);
                    const int gap = s.y2 - a.y2;
                    if (gap > fab_clearance + 4) {
                        std::fprintf(stderr,
                                     "SIDEBAR %s: %d px blank below the last panel"
                                     " at max scroll (FAB clearance %d)\n",
                                     c.name, gap, fab_clearance);
                    }
                    CHECK(gap <= fab_clearance + 4);
                }
            }
        }
    }

    ui_reset_app_screen();
    set_display_size(kWidth, kHeight, kDpi);
}

/* ---- Full-height roots, growing spacers and row buttons (RT-003, RT-014) --- */

/* A root column that fills the body, with a growing spacer that pushes the
 * action to the bottom. */
static const char* kFillColumnJson =
    "[{\"id\":\"root\",\"t\":\"column\",\"grow\":true,\"gap\":8,\"pad\":16,\"children\":["
    "{\"id\":\"hero\",\"t\":\"label\",\"size\":20,\"text\":\"Hero\"},"
    "{\"t\":\"spacer\",\"grow\":true},"
    "{\"id\":\"roll\",\"t\":\"button\",\"text\":\"Roll\",\"fill\":true}"
    "]}]";

/* Two filling buttons in one row: the first must not consume the whole line. */
static const char* kRowButtonsJson =
    "[{\"id\":\"root\",\"t\":\"column\",\"grow\":true,\"gap\":8,\"pad\":16,\"children\":["
    "{\"id\":\"row\",\"t\":\"row\",\"gap\":8,\"children\":["
    "{\"id\":\"keep\",\"t\":\"button\",\"text\":\"Keep\",\"fill\":true},"
    "{\"id\":\"discard\",\"t\":\"button\",\"text\":\"Discard\",\"fill\":true}"
    "]},"
    "{\"t\":\"spacer\",\"grow\":true}"
    "]}]";

/* More content than a short landscape body holds, so it has to scroll. */
static const char* kDenseJson =
    "[{\"id\":\"root\",\"t\":\"column\",\"grow\":true,\"gap\":10,\"pad\":16,\"children\":["
    "{\"t\":\"label\",\"size\":22,\"text\":\"Row one\"},"
    "{\"t\":\"label\",\"size\":22,\"text\":\"Row two\"},"
    "{\"t\":\"label\",\"size\":22,\"text\":\"Row three\"},"
    "{\"t\":\"label\",\"size\":22,\"text\":\"Row four\"},"
    "{\"t\":\"label\",\"size\":22,\"text\":\"Row five\"},"
    "{\"t\":\"label\",\"size\":22,\"text\":\"Row six\"},"
    "{\"t\":\"label\",\"size\":22,\"text\":\"Row seven\"},"
    "{\"t\":\"label\",\"size\":22,\"text\":\"Row eight\"},"
    "{\"t\":\"label\",\"size\":22,\"text\":\"Row nine\"},"
    "{\"t\":\"label\",\"size\":22,\"text\":\"Row ten\"},"
    "{\"t\":\"label\",\"size\":22,\"text\":\"Row eleven\"},"
    "{\"t\":\"label\",\"size\":22,\"text\":\"Row twelve\"},"
    "{\"t\":\"label\",\"size\":22,\"text\":\"Row thirteen\"},"
    "{\"t\":\"label\",\"size\":22,\"text\":\"Row fourteen\"},"
    "{\"t\":\"label\",\"size\":22,\"text\":\"Row fifteen\"},"
    "{\"t\":\"label\",\"size\":22,\"text\":\"Row sixteen\"},"
    "{\"t\":\"label\",\"size\":22,\"text\":\"Row seventeen\"},"
    "{\"t\":\"label\",\"size\":22,\"text\":\"Row eighteen\"},"
    "{\"id\":\"tail\",\"t\":\"spacer\",\"grow\":true},"
    "{\"id\":\"done\",\"t\":\"button\",\"text\":\"Done\",\"fill\":true}"
    "]}]";

static void test_fill_layout_matrix() {
    struct Case { int w; int h; int dpi; const char* name; bool expects_scroll; };
    static const Case kCases[] = {
        /* The dense screen has 18 rows: it scrolls on the two small bodies and
         * fits (no scroll) on the two tall ones. */
        { 640, 960, 240, "640x960@240", true },
        { 1080, 2392, 480, "1080x2392@480", false },
        { 1440, 3200, 560, "1440x3200@560", false },
        { 1280, 800, 240, "1280x800@240 landscape", true },
    };

    UiTheme theme{};
    ui_register_app_screen(1002, "Fill", true, false, kFillColumnJson);
    ui_register_app_screen(1003, "Row", true, false, kRowButtonsJson);
    ui_register_app_screen(1004, "Dense", true, false, kDenseJson);

    for (const Case& c : kCases) {
        set_display_size(c.w, c.h, c.dpi);

        /* 1. A filled root column spans the body, and the growing spacer puts
         *    the action at the bottom instead of under the heading. */
        launch_screen(1002, c.dpi, theme);
        pump(200);
        lv_obj_update_layout(lv_screen_active());
        pump(50);
        {
            lv_obj_t* root = ui_test_node("root");
            lv_obj_t* hero = ui_test_node("hero");
            lv_obj_t* roll = ui_test_node("roll");
            CHECK(root != nullptr);
            CHECK(hero != nullptr);
            CHECK(roll != nullptr);
            if (root && hero && roll) {
                lv_obj_t* body = lv_obj_get_parent(root);
                CHECK(body != nullptr);
                if (body) {
                    const int body_h = lv_obj_get_content_height(body);
                    const int root_h = lv_obj_get_height(root);
                    if (std::abs(root_h - body_h) > 2) {
                        std::fprintf(stderr,
                                     "FILL %s: root column %d px, body content %d px\n",
                                     c.name, root_h, body_h);
                    }
                    CHECK(std::abs(root_h - body_h) <= 2);
                    lv_area_t h, r, b;
                    lv_obj_get_coords(hero, &h);
                    lv_obj_get_coords(roll, &r);
                    lv_obj_get_coords(body, &b);
                    CHECK(r.y1 > h.y2 + body_h / 3);
                    CHECK(r.y2 <= b.y2 + 2);
                }
                UiLayoutIssue issues[32];
                CHECK(ui_layout_check(lv_screen_active(), issues, 32) == 0);
            }
        }

        /* 2. Two filling buttons share the row (the RT-003 regression). */
        launch_screen(1003, c.dpi, theme);
        pump(200);
        lv_obj_update_layout(lv_screen_active());
        pump(50);
        {
            lv_obj_t* keep = ui_test_node("keep");
            lv_obj_t* discard = ui_test_node("discard");
            lv_obj_t* row = ui_test_node("row");
            CHECK(keep != nullptr);
            CHECK(discard != nullptr);
            if (keep && discard && row) {
                lv_area_t a, b;
                lv_obj_get_coords(keep, &a);
                lv_obj_get_coords(discard, &b);
                const int wa = lv_obj_get_width(keep);
                const int wb = lv_obj_get_width(discard);
                if (std::abs(wa - wb) > 2) {
                    std::fprintf(stderr, "ROW %s: button widths %d and %d\n", c.name, wa, wb);
                }
                CHECK(std::abs(wa - wb) <= 2);
                CHECK(wa > 0);
                CHECK(a.y1 == b.y1);
                CHECK(a.x2 <= b.x1);
                /* Neither button may eat the whole line: that is how the second
                 * one used to disappear. */
                CHECK(wa < lv_obj_get_content_width(row) - 4);
            }
            UiLayoutIssue issues[32];
            CHECK(ui_layout_check(lv_screen_active(), issues, 32) == 0);
        }

        /* 3. Dense content scrolls on a short body, and the growing spacer
         *    collapses to nothing rather than pushing the action off-screen. */
        launch_screen(1004, c.dpi, theme);
        pump(200);
        lv_obj_update_layout(lv_screen_active());
        pump(50);
        {
            lv_obj_t* root = ui_test_node("root");
            lv_obj_t* tail = ui_test_node("tail");
            lv_obj_t* done = ui_test_node("done");
            CHECK(root != nullptr);
            CHECK(tail != nullptr);
            CHECK(done != nullptr);
            if (root && tail && done) {
                lv_obj_t* body = lv_obj_get_parent(root);
                CHECK(body != nullptr);
                if (body) {
                    const int scroll_bottom = lv_obj_get_scroll_bottom(body);
                    const int spacer_h = lv_obj_get_height(tail);
                    if (c.expects_scroll) {
                        CHECK(scroll_bottom > 0);
                        CHECK(spacer_h <= 2);
                    } else {
                        CHECK(scroll_bottom == 0);
                    }
                }
            }
            UiLayoutIssue issues[32];
            CHECK(ui_layout_check(lv_screen_active(), issues, 32) == 0);
        }
    }

    ui_reset_app_screen();
    set_display_size(kWidth, kHeight, kDpi);
}

int main() {
    setup_display();
    make_input();

    const struct { const char* name; void (*fn)(); } tests[] = {
        { "snackbar_action_leaves_no_timer", test_snackbar_action_leaves_no_timer },
        { "grid_sizes_children_not_itself", test_grid_sizes_children_not_itself },
        { "dropdown_options_replaced_while_open", test_dropdown_options_replaced_while_open },
        { "every_screen_builds_and_rebuilds", test_every_screen_builds_and_rebuilds },
        { "layout_report_is_well_formed", test_layout_report_is_well_formed },
        { "dialog_body_tap_does_not_dismiss", test_dialog_body_tap_does_not_dismiss },
        { "showcase_window_rebuild_stress", test_showcase_window_rebuild_stress },
        { "lint_timer_survives_display_rebuild", test_lint_timer_survives_display_rebuild },
        { "app_screen_drawing_shapes", test_app_screen_drawing_shapes },
        { "polygon_gradient_is_resolved_in_shape_space",
          test_polygon_gradient_is_resolved_in_shape_space },
        { "full_bleed_caps_text_width", test_full_bleed_caps_text_width },
        { "timeline_final_frame_and_completion", test_timeline_final_frame_and_completion },
        { "timeline_visibility_and_zero_duration", test_timeline_visibility_and_zero_duration },
        { "timeline_cancel_replace_and_reset", test_timeline_cancel_replace_and_reset },
        { "timeline_reduced_motion_lands_immediately", test_timeline_reduced_motion_lands_immediately },
        { "timeline_baked_groups_and_fallback", test_timeline_baked_groups_and_fallback },
        { "group_geometry_and_lint", test_group_geometry_and_lint },
        { "fill_layout_matrix", test_fill_layout_matrix },
        { "layout_matrix", test_layout_matrix },
    };
    for (const auto& test : tests) {
        std::fprintf(stderr, "RUN %s\n", test.name);
        std::fflush(stderr);
        test.fn();
    }

    if (g_indev) {
        lv_indev_delete(g_indev);
        g_indev = nullptr;
    }
    lv_deinit();
    /* Mirrors nativeDestroy(): once LVGL is down, the last screen's drawing
     * resources can go. */
    ui_release_draw_resources();

    if (lvgl_test_live_count() != 0) {
        std::fprintf(stderr, "LEAK: %zu LVGL allocation(s) still live after lv_deinit\n",
                     lvgl_test_live_count());
        ++g_failures;
    }

    if (g_failures == 0) {
        std::printf("native tests: OK\n");
        return 0;
    }
    std::printf("native tests: %d failure(s)\n", g_failures);
    return 1;
}
