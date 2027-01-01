/*
 * Copyright (c) 2026 LVGL Android Framework Contributors
 * SPDX-License-Identifier: MIT
 *
 * This file is part of the LVGL Android Framework.
 * See LICENSE in the project root for full license information.
 *
 * App-defined screens: a Kotlin DSL (com.lvgl.android.ui.LvglUi) serialises a
 * node tree to JSON and the native UI kit renders it here, reusing the exact
 * same widgets and palette as the built-in screens. Interactions are reported
 * back through ui_emit_event() (implemented in lvgl_port.cpp, which owns the
 * JNI bridge).
 *
 * @breadcrumb BC-033
 * @do-not Do not build app screens from the UI thread; ui_build_app_screen runs
 *         on the LVGL thread via launch_screen().
 */
#include "demo_ui.h"
#include "lvgl_anim.h"

#include <android/log.h>
#include <algorithm>
#include <cfloat>
#include <cmath>
#include <cstdlib>
#include <cstring>
#include <map>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

/* LVGL 9.x still exposes lv_obj_add/clear_flag (aliased to add/remove_flag) and
 * emits deprecation noise. They are correct and stable on 9.x, so we silence the
 * warning locally rather than switch to internal APIs. */
#if defined(__clang__) || defined(__GNUC__)
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wdeprecated-declarations"
#endif

namespace lvgl_android {

/* -------------------------------------------------------------------------- */
/* Registry                                                                   */
/* -------------------------------------------------------------------------- */

struct AppScreen {
    std::string title;
    bool        show_back = true;
    bool        full_bleed = false;
    std::string json;
};

/* Screens are registered from the UI thread (JNI) but built and read on the
 * LVGL thread. Guard the registry so a concurrent register/unregister cannot
 * rehash the map while launch_screen() is walking it. */
static std::mutex g_registryMutex;
static std::map<int, AppScreen> g_appScreens;
static int g_currentAppScreen = -1;

/* Node id -> LVGL object, so the event callback can recover the Kotlin id. */
static std::map<lv_obj_t*, std::string> g_nodeIds;
/* Reverse map for O(1) updates from Kotlin. */
static std::map<std::string, lv_obj_t*> g_idToNode;

/* Native timeline state. All access is on the LVGL thread.
 *
 * g_animBase holds the nodes of the app screen that is currently built: it is
 * filled by build_group() and cleared by ui_build_app_screen()/ui_reset_app_screen().
 * A timeline is only accepted for g_currentAppScreen, so a node id can never
 * resolve to another screen's object, and a rebuilt screen starts every group
 * at its built pose. */
struct AnimNodeState {
    float dx = 0.f, dy = 0.f;
    float rot = 0.f, scale = 1.f;
    int   opa = 255;
    bool  visible = true;
};

struct AnimBase {
    int   x = 0, y = 0;
    float rot = 0.f;
    float scale = 1.f;
    int   opa = 255;
    bool  visible = true;
    int   pivotX = 0, pivotY = 0;
    /* Baked cache membership. The outermost animatable group in a canvas is a
     * baked root (isBakedRoot) rendered by a cached snapshot image; every
     * animatable node below it carries the root's id in bakedRoot. [BC-055] */
    std::string bakedRoot;
    bool  isBakedRoot = false;
    /* Last state pushed to the LVGL object. A style setter invalidates the
     * old and the new draw area even when the value did not change, and the
     * timeline timer ticks every 10 ms. Writing only what changed keeps a
     * node whose tracks do not touch a property (a face that only toggles
     * visibility, for example) from invalidating itself every tick. */
    AnimNodeState applied;
    bool appliedValid = true;
};
static std::map<std::string, AnimBase> g_animBase;

/* A baked group: the live tree (root inside a hidden wrapper) stays for
 * re-snapshots, and an lv_image sibling draws the cached bitmap with its own
 * rotation/scale/pivot API, which avoids LVGL's per-frame layer for every
 * transformed container. Pivot and transforms are applied to the image in
 * built coordinates; the snapshot stores children in the group's local frame. */
struct BakedRoot {
    std::string    id;
    lv_obj_t*      image = nullptr;
    lv_obj_t*      wrap = nullptr;
    lv_obj_t*      root = nullptr;
    lv_draw_buf_t* buf = nullptr;
    bool           live = false;
    bool           dirty = false;
};
static std::map<std::string, std::unique_ptr<BakedRoot>> g_bakedRoots;

struct PendingBake {
    std::string id;
    lv_obj_t*   root = nullptr;
    lv_obj_t*   parent = nullptr;
    int32_t     index = 0;
};
static std::vector<PendingBake> g_pendingBakes;
static int g_bakeDepth = 0;
static std::string g_bakeRootId;

static void clear_baked_roots() {
    for (auto& kv : g_bakedRoots) {
        if (kv.second && kv.second->buf) {
            lv_draw_buf_destroy(kv.second->buf);
            kv.second->buf = nullptr;
        }
    }
    g_bakedRoots.clear();
    g_pendingBakes.clear();
    g_bakeDepth = 0;
    g_bakeRootId.clear();
}

enum class AnimProp { X, Y, ROT, SCALE, OPA, VIS };
enum class AnimEase { LINEAR, OUT_QUAD, OUT_CUBIC, IN_OUT_SINE, OUT_BACK, OUT_BOUNCE };

struct AnimTrack {
    std::string node;
    AnimProp    prop = AnimProp::X;
    float       from = 0.f, to = 0.f;
    int         start_ms = 0, duration_ms = 0;
    AnimEase    ease = AnimEase::OUT_CUBIC;
};

struct NativeTimeline {
    int                    screen_id = -1;
    std::string            tag;
    int                    duration_ms = 0;
    uint32_t               start_tick = 0;
    lv_timer_t*            timer = nullptr;
    std::vector<AnimTrack> tracks;
};
static std::vector<std::unique_ptr<NativeTimeline>> g_timelines;

static void cancel_timelines_silent() {
    for (auto& t : g_timelines) {
        if (t && t->timer) {
            lv_timer_delete(t->timer);
            t->timer = nullptr;
        }
    }
    g_timelines.clear();
}

void ui_register_app_screen(int screen_id, const char* title, bool show_back,
                            bool full_bleed, const char* json) {
    AppScreen s;
    s.title      = title ? title : "";
    s.show_back  = show_back;
    s.full_bleed = full_bleed;
    s.json       = json ? json : "";
    std::lock_guard<std::mutex> lock(g_registryMutex);
    g_appScreens[screen_id] = std::move(s);
}

void ui_unregister_app_screen(int screen_id) {
    std::lock_guard<std::mutex> lock(g_registryMutex);
    g_appScreens.erase(screen_id);
}

void ui_reset_app_screen() {
    /* The screen object (and every node on it) is freed by the next build.
     * Clear both maps and the owning screen id so ui_update_node() cannot
     * touch a stale lv_obj_t* after switching to a built-in screen. */
    cancel_timelines_silent();
    g_nodeIds.clear();
    g_idToNode.clear();
    g_animBase.clear();
    clear_baked_roots();
    g_currentAppScreen = -1;
}

/* -------------------------------------------------------------------------- */
/* Minimal JSON reader                                                        */
/* -------------------------------------------------------------------------- */

struct JsonValue {
    enum Type { Null, Bool, Number, String, Array, Object };

    Type type = Null;
    bool b = false;
    long num = 0;
    double d = 0;
    std::string str;
    std::vector<JsonValue> arr;
    std::map<std::string, JsonValue> obj;

    const JsonValue& get(const char* key) const {
        static const JsonValue nullValue;
        auto it = obj.find(key);
        return it == obj.end() ? nullValue : it->second;
    }
    long asInt(long def = 0) const { return type == Number ? num : def; }
    /* Drawing geometry is fractional, so numbers carry a double as well as the
     * integer form the widget properties use. */
    float asFloat(float def = 0.f) const {
        return type == Number ? static_cast<float>(d) : def;
    }
    bool asBool(bool def = false) const { return type == Bool ? b : def; }
    std::string asString(const char* def = "") const {
        return type == String ? str : def;
    }
};

/* -------------------------------------------------------------------------- */
/* Drawing resource pool                                                      */
/* -------------------------------------------------------------------------- */

/* LVGL stores the descriptor passed to lv_obj_set_style_bg_grad() by pointer,
 * not by value - the generated accessor says "the pointed instance must exist
 * while Widget is alive" - and a polygon's pixels live in a draw buffer the
 * canvas does not free. Both are owned here and released once the screen that
 * created them has been destroyed, which keeps them bounded across rebuilds.
 * @invariant every allocation below outlives the objects that reference it
 */
static std::vector<lv_grad_dsc_t*> g_gradients;
static std::vector<lv_draw_buf_t*> g_draw_bufs;
static std::vector<lv_point_precise_t*> g_point_arrays;

void ui_release_draw_resources() {
    for (lv_grad_dsc_t* g : g_gradients) lv_free(g);
    g_gradients.clear();
    for (lv_draw_buf_t* b : g_draw_bufs) lv_draw_buf_destroy(b);
    g_draw_bufs.clear();
    for (lv_point_precise_t* p : g_point_arrays) lv_free(p);
    g_point_arrays.clear();
}

namespace {

static lv_obj_t* build_node(const JsonValue& node, lv_obj_t* parent);

struct JsonParser {
    /* The text must outlive the parser. Every caller passes either a named
     * std::string (a screen's stored JSON) or a `const char*` literal; the
     * `const char*` overload owns a copy, because binding a temporary
     * std::string to `s` dangles the moment the constructor returns - ASAN
     * reported it as a stack-use-after-scope read in skipWs() on every
     * ui_update_node() call.
     * @trap never bind a temporary here: the rvalue overload is deleted. */
    std::string owned;
    const std::string& s;
    size_t i = 0;

    explicit JsonParser(const std::string& text) : s(text) {}
    explicit JsonParser(const char* text) : owned(text ? text : ""), s(owned) {}
    explicit JsonParser(std::string&&) = delete;

    void skipWs() {
        while (i < s.size()) {
            char c = s[i];
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') i++;
            else break;
        }
    }

    char peek() {
        skipWs();
        return i < s.size() ? s[i] : '\0';
    }

    char next() {
        skipWs();
        return i < s.size() ? s[i++] : '\0';
    }

    void expect(char c) {
        if (next() != c) {
            /* Tolerate malformed input: the builder falls back to defaults. */
        }
    }

    std::string parseString() {
        std::string out;
        if (next() != '"') return out;
        while (i < s.size()) {
            char c = s[i++];
            if (c == '"') break;
            if (c == '\\' && i < s.size()) {
                char e = s[i++];
                switch (e) {
                    case 'n': out.push_back('\n'); break;
                    case 't': out.push_back('\t'); break;
                    case 'r': out.push_back('\r'); break;
                    case 'b': out.push_back('\b'); break;
                    case 'f': out.push_back('\f'); break;
                    case 'u': {
                        if (i + 4 <= s.size()) {
                            long cp = strtol(s.substr(i, 4).c_str(), nullptr, 16);
                            i += 4;
                            if (cp < 0x80) {
                                out.push_back(static_cast<char>(cp));
                            } else if (cp < 0x800) {
                                out.push_back(static_cast<char>(0xC0 | (cp >> 6)));
                                out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
                            } else {
                                out.push_back(static_cast<char>(0xE0 | (cp >> 12)));
                                out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
                                out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
                            }
                        }
                        break;
                    }
                    default: out.push_back(e); break;
                }
            } else {
                out.push_back(c);
            }
        }
        return out;
    }

    JsonValue parse() {
        JsonValue v;
        char c = peek();
        if (c == '{') {
            next();
            v.type = JsonValue::Object;
            while (peek() != '}' && i < s.size()) {
                std::string key = parseString();
                expect(':');
                v.obj[key] = parse();
                if (peek() == ',') next();
            }
            expect('}');
        } else if (c == '[') {
            next();
            v.type = JsonValue::Array;
            while (peek() != ']' && i < s.size()) {
                v.arr.push_back(parse());
                if (peek() == ',') next();
            }
            expect(']');
        } else if (c == '"') {
            v.type = JsonValue::String;
            v.str = parseString();
        } else if (c == 't' || c == 'f') {
            v.type = JsonValue::Bool;
            if (i + 4 <= s.size() && s.compare(i, 4, "true") == 0) { i += 4; v.b = true; }
            else if (i + 5 <= s.size() && s.compare(i, 5, "false") == 0) { i += 5; v.b = false; }
        } else {
            v.type = JsonValue::Number;
            size_t start = i;
            if (i < s.size() && (s[i] == '-' || s[i] == '+')) i++;
            while (i < s.size() && ((s[i] >= '0' && s[i] <= '9') ||
                                    s[i] == '.' || s[i] == 'e' || s[i] == 'E' ||
                                    s[i] == '-' || s[i] == '+')) {
                i++;
            }
            v.num = strtol(s.substr(start, i - start).c_str(), nullptr, 10);
            v.d   = strtod(s.substr(start, i - start).c_str(), nullptr);
        }
        return v;
    }
};

/* -------------------------------------------------------------------------- */
/* Event dispatch                                                             */
/* -------------------------------------------------------------------------- */

static void ui_node_event(lv_event_t* e) {
    /* current_target is the object whose handler is running; fall back to the
     * original target for widgets that re-send a value event from a child
     * (LVGL's dropdown popup is one such case). */
    lv_obj_t* target = static_cast<lv_obj_t*>(lv_event_get_current_target(e));
    if (!target || g_nodeIds.find(target) == g_nodeIds.end()) {
        target = static_cast<lv_obj_t*>(lv_event_get_target(e));
    }
    if (!target) return;

    auto it = g_nodeIds.find(target);
    if (it == g_nodeIds.end()) return;

    std::string type;
    int value = 0;
    switch (lv_event_get_code(e)) {
        case LV_EVENT_CLICKED:
            type = "click";
            break;
        case LV_EVENT_VALUE_CHANGED:
            if (lv_obj_check_type(target, &lv_slider_class)) {
                type = "value";
                value = lv_slider_get_value(target);
            } else if (lv_obj_check_type(target, &lv_switch_class) ||
                       lv_obj_check_type(target, &lv_checkbox_class)) {
                type = "toggle";
                value = lv_obj_has_state(target, LV_STATE_CHECKED) ? 1 : 0;
            } else if (lv_obj_check_type(target, &lv_dropdown_class)) {
                type = "select";
                value = lv_dropdown_get_selected(target);
            }
            break;
        default:
            return;
    }
    if (type.empty()) return;
    ui_emit_event(g_currentAppScreen, it->second.c_str(), type.c_str(), value);
}

/* -------------------------------------------------------------------------- */
/* Drawing shapes                                                             */
/* -------------------------------------------------------------------------- */

/* Canvas dp -> px. Unlike ui_dpx() this keeps fractional dp and may return 0:
 * a shape's own geometry is not required to be at least one pixel. */
static int shape_px(float dp) {
    const int dpi = ui_dpi() > 0 ? ui_dpi() : 160;
    return static_cast<int>(std::lround(dp * static_cast<float>(dpi) / 160.0f));
}

static lv_grad_dsc_t* own_gradient() {
    lv_grad_dsc_t* g = static_cast<lv_grad_dsc_t*>(lv_malloc(sizeof(lv_grad_dsc_t)));
    if (!g) return nullptr;
    lv_memzero(g, sizeof(*g));
    g_gradients.push_back(g);
    return g;
}

/* A plain, non-interactive object placed by absolute canvas coordinates. */
static lv_obj_t* shape_obj(lv_obj_t* parent, int x, int y, int w, int h) {
    lv_obj_t* o = lv_obj_create(parent);
    lv_obj_set_pos(o, x, y);
    lv_obj_set_size(o, w, h);
    lv_obj_set_style_pad_all(o, 0, 0);
    lv_obj_set_style_border_width(o, 0, 0);
    lv_obj_set_style_bg_opa(o, LV_OPA_TRANSP, 0);
    ui_decorative(o);
    return o;
}

/* Applies a fill paint to an object's background.
 *
 * Gradient geometry arrives in canvas dp, but LVGL resolves a gradient in the
 * object's own coordinate space, so the shape's origin is subtracted. */
static void apply_fill(lv_obj_t* obj, const JsonValue& fill, int origin_x, int origin_y,
                       int box_w, int box_h) {
    if (fill.type != JsonValue::Object) {
        lv_obj_set_style_bg_opa(obj, LV_OPA_TRANSP, 0);
        return;
    }

    const std::string kind = fill.get("k").asString("solid");
    const lv_color_t a = to_lv_color(static_cast<int>(fill.get("a").asInt(0)));

    if (kind == "solid") {
        lv_obj_set_style_bg_color(obj, a, 0);
        lv_obj_set_style_bg_opa(obj, static_cast<lv_opa_t>(fill.get("o").asInt(255)), 0);
        return;
    }

    lv_grad_dsc_t* grad = own_gradient();
    if (!grad) {
        lv_obj_set_style_bg_color(obj, a, 0);
        return;
    }
    /* Two stops is LVGL's default maximum and is all a dial needs: centre to
     * edge for the dial disc, facet to facet for a hand. */
    const lv_color_t b = to_lv_color(static_cast<int>(fill.get("b").asInt(0)));
    const lv_color_t stops[2] = { a, b };
    const lv_opa_t opas[2] = { LV_OPA_COVER, LV_OPA_COVER };
    lv_grad_init_stops(grad, stops, opas, nullptr, 2);
    /* shape_obj() starts every shape fully transparent, so the gradient needs
     * an opaque background to be drawn into. */
    lv_obj_set_style_bg_opa(obj, LV_OPA_COVER, 0);

    if (kind == "radial") {
        const int cx = shape_px(fill.get("cx").asFloat()) - origin_x;
        const int cy = shape_px(fill.get("cy").asFloat()) - origin_y;
        const int r  = shape_px(fill.get("r").asFloat());
        lv_grad_radial_init(grad, cx, cy, cx + r, cy, LV_GRAD_EXTEND_PAD);
    } else if (kind == "conical") {
        /* A sunburst: `cycles` light/dark pairs around the circle. The stops are
         * spread so the wrap from the last back to the first is the same step as
         * any other, which is what makes the pattern seamless. */
        const int cx = shape_px(fill.get("cx").asFloat()) - origin_x;
        const int cy = shape_px(fill.get("cy").asFloat()) - origin_y;
        int cycles = static_cast<int>(fill.get("n").asInt(32));
        if (cycles < 1) cycles = 1;
        if (cycles * 2 > LV_GRADIENT_MAX_STOPS) cycles = LV_GRADIENT_MAX_STOPS / 2;
        const int count = cycles * 2;
        const lv_opa_t from_opa = static_cast<lv_opa_t>(fill.get("oa").asInt(255));
        const lv_opa_t to_opa   = static_cast<lv_opa_t>(fill.get("ob").asInt(0));

        std::vector<lv_color_t> colors(static_cast<size_t>(count));
        std::vector<lv_opa_t> opas(static_cast<size_t>(count));
        std::vector<uint8_t> fracs(static_cast<size_t>(count));
        for (int i = 0; i < count; i++) {
            const bool light = (i % 2) == 0;
            colors[static_cast<size_t>(i)] = light ? a : b;
            opas[static_cast<size_t>(i)] = light ? from_opa : to_opa;
            fracs[static_cast<size_t>(i)] = static_cast<uint8_t>((i * 256 / count) & 0xFF);
        }
        lv_grad_init_stops(grad, colors.data(), opas.data(), fracs.data(), count);
        lv_grad_conical_init(grad, cx, cy, 0, 360, LV_GRAD_EXTEND_PAD);
    } else {
        /* Without explicit endpoints the gradient runs left to right across the
         * shape, which is what a flat metallic fill wants. */
        const int x1 = fill.get("x1").type == JsonValue::Number
                           ? shape_px(fill.get("x1").asFloat()) - origin_x : 0;
        const int y1 = fill.get("y1").type == JsonValue::Number
                           ? shape_px(fill.get("y1").asFloat()) - origin_y : box_h / 2;
        const int x2 = fill.get("x2").type == JsonValue::Number
                           ? shape_px(fill.get("x2").asFloat()) - origin_x : box_w;
        const int y2 = fill.get("y2").type == JsonValue::Number
                           ? shape_px(fill.get("y2").asFloat()) - origin_y : box_h / 2;
        lv_grad_linear_init(grad, x1, y1, x2, y2, LV_GRAD_EXTEND_PAD);
    }
    lv_obj_set_style_bg_grad(obj, grad, 0);
}

/* Applies a stroke colour and width to an object's border. */
static void apply_stroke(lv_obj_t* obj, const JsonValue& node) {
    const JsonValue& stroke = node.get("stroke");
    if (stroke.type != JsonValue::Number) return;
    lv_obj_set_style_border_width(obj, shape_px(node.get("sw").asFloat(1)), 0);
    lv_obj_set_style_border_color(obj, to_lv_color(static_cast<int>(stroke.asInt(0))), 0);
    lv_obj_set_style_border_opa(obj, LV_OPA_COVER, 0);
    lv_obj_set_style_border_side(obj, LV_BORDER_SIDE_FULL, 0);
}

/* Applies rotation, scale and pivot.
 *
 * The pivot arrives in canvas dp and LVGL wants it relative to the object's own
 * top-left corner. The position set by lv_obj_set_pos() is readable through the
 * x/y style properties, so this is correct at build time as well as on update,
 * before the first layout pass has run.
 *
 * @trap The pivot must lie inside the shape's own bounds. LVGL renders a
 *       rotated object into a layer sized to that object, so a pivot far
 *       outside it clips the rotated result.
 */
static void apply_transform(lv_obj_t* obj, const JsonValue& v) {
    const JsonValue& rot = v.get("rot");
    if (rot.type == JsonValue::Number) {
        lv_obj_set_style_transform_rotation(
            obj, static_cast<int32_t>(std::lround(rot.asFloat() * 10.0f)), 0);
    }
    const JsonValue& scale = v.get("scale");
    if (scale.type == JsonValue::Number) {
        const int32_t s = static_cast<int32_t>(std::lround(scale.asFloat() * 256.0f));
        lv_obj_set_style_transform_scale_x(obj, s, 0);
        lv_obj_set_style_transform_scale_y(obj, s, 0);
    }
    const JsonValue& px = v.get("px");
    if (px.type == JsonValue::Number) {
        lv_obj_set_style_transform_pivot_x(
            obj, shape_px(px.asFloat()) - lv_obj_get_style_x(obj, LV_PART_MAIN), 0);
    }
    const JsonValue& py = v.get("py");
    if (py.type == JsonValue::Number) {
        lv_obj_set_style_transform_pivot_y(
            obj, shape_px(py.asFloat()) - lv_obj_get_style_y(obj, LV_PART_MAIN), 0);
    }
}

/* ---- Polygon rasteriser -------------------------------------------------- */
/*
 * LVGL's own vector engine is optional and needs ThorVG, which is ~840 KB of
 * source across 137 files. That is out of proportion for the handful of small
 * filled shapes a dial uses, and it would spend the framework's size budget
 * (ADR-015) on every app that links it. Polygons are therefore rasterised here:
 * a scanline fill with 4x4 supersampling written straight into an ARGB8888
 * draw buffer.
 *
 * The result is a canvas, and a canvas is an lv_image subclass, so a rasterised
 * shape rotates and scales like any other object and its pixels are computed
 * once at build time instead of on every frame.
 *
 * @breadcrumb BC-039
 */

/* Even-odd rule. The polygons involved are small (a hand, an index, an arc
 * band), so the per-subsample cost is irrelevant next to the one-off
 * rasterisation. */
static bool point_in_polygon(const float* pts, int count, float x, float y) {
    bool inside = false;
    for (int i = 0, j = count - 1; i < count; j = i++) {
        const float xi = pts[i * 2];
        const float yi = pts[i * 2 + 1];
        const float xj = pts[j * 2];
        const float yj = pts[j * 2 + 1];
        if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) {
            inside = !inside;
        }
    }
    return inside;
}

/* A resolved fill paint, so the per-pixel loop never touches the JSON tree. */
struct FillSpec {
    bool         gradient = false;
    bool         radial   = false;
    lv_color32_t from     = {0, 0, 0, 255};
    lv_color32_t to       = {0, 0, 0, 255};
    float        x1 = 0, y1 = 0, x2 = 1, y2 = 0;
};

static lv_color32_t color32_of(int rgb, int opa) {
    const lv_color_t c = to_lv_color(rgb);
    lv_color32_t out;
    out.red   = c.red;
    out.green = c.green;
    out.blue  = c.blue;
    out.alpha = static_cast<uint8_t>(opa < 0 ? 0 : (opa > 255 ? 255 : opa));
    return out;
}

/* Resolves a fill paint into a spec the per-pixel loop can sample.
 *
 * Gradient geometry arrives in canvas dp and the rasteriser works in buffer
 * pixels, so the shape's origin is subtracted and the result is scaled. Without
 * that a gradient whose coordinates are far from the shape's own origin clamps
 * to one end: the bottom VI rendered flat white while the top XII looked right,
 * and every hand rendered uniformly light.
 */
static FillSpec resolve_fill(const JsonValue& fill, int origin_x, int origin_y, int w, int h) {
    FillSpec spec;
    if (fill.type != JsonValue::Object) return spec;
    const std::string kind = fill.get("k").asString("solid");
    spec.from = color32_of(static_cast<int>(fill.get("a").asInt(0)),
                           static_cast<int>(fill.get("o").asInt(255)));
    if (kind == "solid") return spec;

    spec.gradient = true;
    spec.radial   = (kind == "radial");
    spec.to       = color32_of(static_cast<int>(fill.get("b").asInt(0)), 255);
    if (spec.radial) {
        spec.x1 = static_cast<float>(shape_px(fill.get("cx").asFloat()) - origin_x);
        spec.y1 = static_cast<float>(shape_px(fill.get("cy").asFloat()) - origin_y);
        spec.x2 = static_cast<float>(shape_px(fill.get("r").asFloat()));
        if (spec.x2 <= 0.f) spec.x2 = 1.f;
    } else {
        /* Without explicit endpoints the gradient runs left to right across the
         * shape, which is what a flat metallic fill wants. */
        spec.x1 = fill.get("x1").type == JsonValue::Number
                      ? static_cast<float>(shape_px(fill.get("x1").asFloat()) - origin_x) : 0.f;
        spec.y1 = fill.get("y1").type == JsonValue::Number
                      ? static_cast<float>(shape_px(fill.get("y1").asFloat()) - origin_y)
                      : static_cast<float>(h) / 2.f;
        spec.x2 = fill.get("x2").type == JsonValue::Number
                      ? static_cast<float>(shape_px(fill.get("x2").asFloat()) - origin_x)
                      : static_cast<float>(w);
        spec.y2 = fill.get("y2").type == JsonValue::Number
                      ? static_cast<float>(shape_px(fill.get("y2").asFloat()) - origin_y)
                      : static_cast<float>(h) / 2.f;
    }
    return spec;
}

/* Colour of the fill at a point, in buffer pixels. */
static lv_color32_t sample_fill(const FillSpec& spec, float x, float y) {
    if (!spec.gradient) return spec.from;

    float t;
    if (spec.radial) {
        const float dx = x - spec.x1;
        const float dy = y - spec.y1;
        t = std::sqrt(dx * dx + dy * dy) / spec.x2;
    } else {
        const float dx = spec.x2 - spec.x1;
        const float dy = spec.y2 - spec.y1;
        const float len2 = dx * dx + dy * dy;
        t = len2 > 0.f ? ((x - spec.x1) * dx + (y - spec.y1) * dy) / len2 : 0.f;
    }
    t = t < 0.f ? 0.f : (t > 1.f ? 1.f : t);

    lv_color32_t out;
    out.red   = static_cast<uint8_t>(spec.from.red   + (spec.to.red   - spec.from.red)   * t);
    out.green = static_cast<uint8_t>(spec.from.green + (spec.to.green - spec.from.green) * t);
    out.blue  = static_cast<uint8_t>(spec.from.blue  + (spec.to.blue  - spec.from.blue)  * t);
    out.alpha = static_cast<uint8_t>(spec.from.alpha + (spec.to.alpha - spec.from.alpha) * t);
    return out;
}

/* Fills a polygon into an ARGB8888 draw buffer with 4x4 supersampling. */
static void rasterize_polygon(lv_draw_buf_t* buf, const float* pts, int count,
                              const FillSpec& spec) {
    if (!buf || !buf->data || count < 3) return;
    const int w = static_cast<int>(buf->header.w);
    const int h = static_cast<int>(buf->header.h);
    const int stride = static_cast<int>(buf->header.stride);
    uint8_t* pixels = static_cast<uint8_t*>(buf->data);

    for (int y = 0; y < h; ++y) {
        uint8_t* row = pixels + static_cast<size_t>(y) * stride;
        for (int x = 0; x < w; ++x) {
            int hits = 0;
            for (int sy = 0; sy < 4; ++sy) {
                const float py = y + (sy + 0.5f) * 0.25f;
                for (int sx = 0; sx < 4; ++sx) {
                    if (point_in_polygon(pts, count, x + (sx + 0.5f) * 0.25f, py)) ++hits;
                }
            }
            if (hits == 0) continue;
            lv_color32_t c = sample_fill(spec, x + 0.5f, y + 0.5f);
            /* Coverage scales the alpha, which is what smooths the edge. */
            c.alpha = static_cast<uint8_t>((c.alpha * hits + 8) / 16);
            uint8_t* p = row + static_cast<size_t>(x) * 4;
            p[0] = c.blue;
            p[1] = c.green;
            p[2] = c.red;
            p[3] = c.alpha;
        }
    }
}

/* A canvas of the given size at the given position, with a cleared ARGB8888
 * buffer handed back so the caller can rasterise into it before the canvas is
 * pointed at it. */
static lv_obj_t* shape_canvas(lv_obj_t* parent, int origin_x, int origin_y, int w, int h,
                              lv_draw_buf_t** out_buf) {
    *out_buf = nullptr;
    lv_obj_t* canvas = lv_canvas_create(parent);
    lv_obj_set_pos(canvas, origin_x, origin_y);
    lv_obj_set_size(canvas, w, h);
    ui_decorative(canvas);

    lv_draw_buf_t* buf = lv_draw_buf_create(w, h, LV_COLOR_FORMAT_ARGB8888, 0);
    if (!buf) {
        lv_obj_delete(canvas);
        return nullptr;
    }
    g_draw_bufs.push_back(buf);
    lv_memzero(buf->data, buf->data_size);
    *out_buf = buf;
    return canvas;
}

/* Bounds of a flat point list, in the list's own units. */
static void points_bounds(const std::vector<float>& pts, float& min_x, float& min_y,
                          float& max_x, float& max_y) {
    min_x = min_y = FLT_MAX;
    max_x = max_y = -FLT_MAX;
    for (size_t i = 0; i + 1 < pts.size(); i += 2) {
        if (pts[i] < min_x) min_x = pts[i];
        if (pts[i] > max_x) max_x = pts[i];
        if (pts[i + 1] < min_y) min_y = pts[i + 1];
        if (pts[i + 1] > max_y) max_y = pts[i + 1];
    }
}

/* Re-expresses canvas dp points in the shape's own buffer pixels. */
static void to_buffer_pixels(std::vector<float>& pts, int origin_x, int origin_y) {
    for (size_t i = 0; i + 1 < pts.size(); i += 2) {
        pts[i]     = static_cast<float>(shape_px(pts[i]) - origin_x);
        pts[i + 1] = static_cast<float>(shape_px(pts[i + 1]) - origin_y);
    }
}

static lv_obj_t* build_polygon(const JsonValue& node, lv_obj_t* parent) {
    const JsonValue& src = node.get("points");
    if (src.type != JsonValue::Array || src.arr.size() < 6) return nullptr;

    std::vector<float> pts;
    pts.reserve(src.arr.size());
    for (const auto& v : src.arr) pts.push_back(v.asFloat());

    float min_x, min_y, max_x, max_y;
    points_bounds(pts, min_x, min_y, max_x, max_y);

    const int origin_x = shape_px(min_x);
    const int origin_y = shape_px(min_y);
    const int w = shape_px(max_x) - origin_x;
    const int h = shape_px(max_y) - origin_y;
    if (w <= 0 || h <= 0) return nullptr;

    lv_draw_buf_t* buf = nullptr;
    lv_obj_t* canvas = shape_canvas(parent, origin_x, origin_y, w, h, &buf);
    if (!canvas) return nullptr;

    to_buffer_pixels(pts, origin_x, origin_y);
    rasterize_polygon(buf, pts.data(), static_cast<int>(pts.size() / 2),
                      resolve_fill(node.get("fill"), origin_x, origin_y, w, h));
    lv_canvas_set_draw_buf(canvas, buf);

    apply_transform(canvas, node);
    return canvas;
}

/* An arc drawn as a filled band: the outer arc forward, the inner arc back,
 * closed with a semicircular cap at each end when rounded. */
static lv_obj_t* build_arcshape(const JsonValue& node, lv_obj_t* parent) {
    const float cx    = node.get("cx").asFloat();
    const float cy    = node.get("cy").asFloat();
    const float r     = node.get("r").asFloat();
    const float start = node.get("start").asFloat();
    const float sweep = node.get("sweep").asFloat();
    const float width = node.get("sw").asFloat(2);
    if (r <= 0.f || sweep == 0.f) return nullptr;

    const float half  = width / 2.f;
    const float outer = r + half;
    const float inner = r - half > 0.0001f ? r - half : 0.0001f;
    const bool rounded = node.get("rounded").asBool();

    /* Sample count scales with the sweep, so a full ring stays smooth without
     * wasting points on a short arc. */
    const int steps = static_cast<int>(std::fabs(sweep) / 3.f) + 2;
    const float end_angle = start + sweep;
    const float end_x = cx + r * std::cos(end_angle * 0.0174532925f);
    const float end_y = cy + r * std::sin(end_angle * 0.0174532925f);
    const float start_x = cx + r * std::cos(start * 0.0174532925f);
    const float start_y = cy + r * std::sin(start * 0.0174532925f);

    std::vector<float> pts;
    pts.reserve(static_cast<size_t>(steps) * 4 + 24);
    auto add = [&pts](float angle_deg, float radius, float ccx, float ccy) {
        const float a = angle_deg * 0.0174532925f;
        pts.push_back(ccx + radius * std::cos(a));
        pts.push_back(ccy + radius * std::sin(a));
    };

    for (int i = 0; i <= steps; ++i) {
        add(start + sweep * static_cast<float>(i) / steps, outer, cx, cy);
    }
    if (rounded) {
        const float dir = sweep > 0.f ? 1.f : -1.f;
        for (int i = 1; i < 8; ++i) {
            add(end_angle + dir * 90.f * static_cast<float>(i) / 8.f, half, end_x, end_y);
        }
    }
    for (int i = steps; i >= 0; --i) {
        add(start + sweep * static_cast<float>(i) / steps, inner, cx, cy);
    }
    if (rounded) {
        const float dir = sweep > 0.f ? -1.f : 1.f;
        for (int i = 1; i < 8; ++i) {
            add(start + dir * 90.f * static_cast<float>(i) / 8.f, half, start_x, start_y);
        }
    }

    float min_x, min_y, max_x, max_y;
    points_bounds(pts, min_x, min_y, max_x, max_y);
    const int origin_x = shape_px(min_x);
    const int origin_y = shape_px(min_y);
    const int w = shape_px(max_x) - origin_x;
    const int h = shape_px(max_y) - origin_y;
    if (w <= 0 || h <= 0) return nullptr;

    lv_draw_buf_t* buf = nullptr;
    lv_obj_t* canvas = shape_canvas(parent, origin_x, origin_y, w, h, &buf);
    if (!canvas) return nullptr;

    to_buffer_pixels(pts, origin_x, origin_y);
    /* A stroke is a filled band, so the arc's colour is the band's fill. */
    rasterize_polygon(buf, pts.data(), static_cast<int>(pts.size() / 2),
                      FillSpec{false, false,
                               color32_of(static_cast<int>(node.get("c").asInt(0)), 255),
                               color32_of(0, 255), 0, 0, 1, 0});
    lv_canvas_set_draw_buf(canvas, buf);

    apply_transform(canvas, node);
    return canvas;
}

/* ---- Widget-backed shapes ------------------------------------------------ */

static lv_obj_t* build_circle(const JsonValue& node, lv_obj_t* parent) {
    const int cx = shape_px(node.get("cx").asFloat());
    const int cy = shape_px(node.get("cy").asFloat());
    const int d  = shape_px(node.get("r").asFloat()) * 2;
    if (d <= 0) return nullptr;
    lv_obj_t* o = shape_obj(parent, cx - d / 2, cy - d / 2, d, d);
    lv_obj_set_style_radius(o, LV_RADIUS_CIRCLE, 0);
    apply_fill(o, node.get("fill"), cx - d / 2, cy - d / 2, d, d);
    apply_stroke(o, node);
    apply_transform(o, node);
    return o;
}

static lv_obj_t* build_rect(const JsonValue& node, lv_obj_t* parent) {
    const int x = shape_px(node.get("x").asFloat());
    const int y = shape_px(node.get("y").asFloat());
    const int w = shape_px(node.get("w").asFloat());
    const int h = shape_px(node.get("h").asFloat());
    if (w <= 0 || h <= 0) return nullptr;
    lv_obj_t* o = shape_obj(parent, x, y, w, h);
    const float radius = node.get("radius").asFloat();
    if (radius > 0.f) lv_obj_set_style_radius(o, shape_px(radius), 0);
    apply_fill(o, node.get("fill"), x, y, w, h);
    apply_stroke(o, node);
    apply_transform(o, node);
    return o;
}

static lv_obj_t* build_line(const JsonValue& node, lv_obj_t* parent) {
    const int x1 = shape_px(node.get("x1").asFloat());
    const int y1 = shape_px(node.get("y1").asFloat());
    const int x2 = shape_px(node.get("x2").asFloat());
    const int y2 = shape_px(node.get("y2").asFloat());
    const int origin_x = x1 < x2 ? x1 : x2;
    const int origin_y = y1 < y2 ? y1 : y2;

    lv_obj_t* o = lv_line_create(parent);
    lv_obj_set_pos(o, origin_x, origin_y);
    ui_decorative(o);

    /* lv_line_set_points() keeps the caller's array rather than copying it, so
     * the points are owned by the draw-resource pool and outlive the object. */
    lv_point_precise_t* points =
        static_cast<lv_point_precise_t*>(lv_malloc(sizeof(lv_point_precise_t) * 2));
    if (!points) {
        lv_obj_delete(o);
        return nullptr;
    }
    g_point_arrays.push_back(points);
    points[0].x = x1 - origin_x;
    points[0].y = y1 - origin_y;
    points[1].x = x2 - origin_x;
    points[1].y = y2 - origin_y;
    lv_line_set_points(o, points, 2);

    lv_obj_set_style_line_width(o, shape_px(node.get("sw").asFloat(1)), 0);
    lv_obj_set_style_line_color(o, to_lv_color(static_cast<int>(node.get("c").asInt(0))), 0);
    lv_obj_set_style_line_rounded(o, node.get("rounded").asBool(), 0);
    apply_transform(o, node);
    return o;
}

static lv_obj_t* build_canvas_text(const JsonValue& node, lv_obj_t* parent) {
    const int x = shape_px(node.get("x").asFloat());
    const int y = shape_px(node.get("y").asFloat());
    lv_obj_t* o = ui_make_label(parent, node.get("text").asString().c_str(),
                                node.get("size").asInt(14),
                                to_lv_color(static_cast<int>(node.get("c").asInt(0))));
    lv_obj_set_pos(o, x, y);

    const int box = shape_px(node.get("box").asInt(0));
    const std::string align = node.get("align").asString("left");
    if (box > 0) {
        lv_obj_set_width(o, box);
        lv_label_set_long_mode(o, LV_LABEL_LONG_MODE_CLIP);
        lv_obj_set_style_text_align(o, align == "center" ? LV_TEXT_ALIGN_CENTER
                                         : align == "right"  ? LV_TEXT_ALIGN_RIGHT
                                                         : LV_TEXT_ALIGN_LEFT,
                                    0);
    }
    apply_transform(o, node);
    return o;
}

/* Builds one drawing shape. Returns nullptr when the node is malformed. */
static lv_obj_t* build_shape(lv_obj_t* parent, const JsonValue& node, const std::string& type) {
    if (type == "circle")  return build_circle(node, parent);
    if (type == "rect")    return build_rect(node, parent);
    if (type == "line")    return build_line(node, parent);
    if (type == "text")    return build_canvas_text(node, parent);
    if (type == "polygon") return build_polygon(node, parent);
    if (type == "arcshape") return build_arcshape(node, parent);
    return nullptr;
}

/* Turns a pending animatable group into a baked root: its children are
 * snapshotted into an ARGB8888 bitmap once, the live tree moves into a hidden
 * wrapper (kept for re-snapshots when a nested face flips visibility), and an
 * lv_image sibling renders the bitmap with the image widget's own transform.
 * Returns false if the snapshot cannot be made; the caller then restores the
 * built transform on the live group. [BC-055] */
static bool bake_make(const PendingBake& pb) {
    lv_obj_t* root = pb.root;
    auto base_it = g_animBase.find(pb.id);
    if (!root || base_it == g_animBase.end()) return false;
    AnimBase& base = base_it->second;
    lv_obj_update_layout(root);
    const int w = lv_obj_get_width(root);
    const int h = lv_obj_get_height(root);
    if (w <= 0 || h <= 0) {
        LV_LOG_WARN("baked group '%s' skipped: size %dx%d", pb.id.c_str(), w, h);
        return false;
    }
    /* The snapshot must be exactly the group's bounds: a draw area inflated by
     * a style (border, shadow, built transform) would shift the pivot. */
    lv_draw_buf_t* buf = lv_snapshot_create_draw_buf(root, LV_COLOR_FORMAT_ARGB8888);
    if (!buf) {
        LV_LOG_WARN("baked group '%s': no buffer for %dx%d", pb.id.c_str(), w, h);
        return false;
    }
    if (static_cast<int>(buf->header.w) != w || static_cast<int>(buf->header.h) != h) {
        LV_LOG_WARN("baked group '%s' skipped: snapshot %ux%u for %dx%d",
                    pb.id.c_str(), (unsigned)buf->header.w, (unsigned)buf->header.h, w, h);
        lv_draw_buf_destroy(buf);
        return false;
    }
    lv_draw_buf_clear(buf, NULL);
    if (lv_snapshot_take_to_draw_buf(root, LV_COLOR_FORMAT_ARGB8888, buf) != LV_RESULT_OK) {
        LV_LOG_WARN("baked group '%s': snapshot failed", pb.id.c_str());
        lv_draw_buf_destroy(buf);
        return false;
    }

    auto br = std::make_unique<BakedRoot>();
    br->id = pb.id;
    br->root = root;
    br->buf = buf;

    /* The wrapper sits at the parent's origin so the root keeps its built
     * coordinates; it is hidden so the live tree is never rendered. */
    lv_obj_t* wrap = lv_obj_create(pb.parent);
    lv_obj_set_style_pad_all(wrap, 0, 0);
    lv_obj_set_style_border_width(wrap, 0, 0);
    lv_obj_set_style_bg_opa(wrap, LV_OPA_TRANSP, 0);
    lv_obj_set_style_radius(wrap, 0, 0);
    lv_obj_remove_flag(wrap, LV_OBJ_FLAG_SCROLLABLE);
    lv_obj_set_pos(wrap, 0, 0);
    lv_obj_set_size(wrap, 1, 1);
    ui_decorative(wrap);
    lv_obj_add_flag(wrap, LV_OBJ_FLAG_HIDDEN);
    lv_obj_set_parent(root, wrap);

    lv_obj_t* image = lv_image_create(pb.parent);
    ui_decorative(image);
    lv_obj_remove_flag(image, LV_OBJ_FLAG_SCROLLABLE);
    lv_obj_set_style_pad_all(image, 0, 0);
    lv_obj_set_style_border_width(image, 0, 0);
    lv_obj_set_style_bg_opa(image, LV_OPA_TRANSP, 0);
    lv_obj_set_style_radius(image, 0, 0);
    lv_image_set_inner_align(image, LV_IMAGE_ALIGN_TOP_LEFT);
    lv_image_set_src(image, buf);
    lv_obj_set_size(image, w, h);
    lv_obj_set_pos(image, base.x, base.y);
    lv_image_set_pivot(image, base.pivotX, base.pivotY);
    const int32_t s = static_cast<int32_t>(std::lround(base.scale * 256.f));
    lv_image_set_scale(image, static_cast<uint32_t>(s < 1 ? 1 : s));
    lv_image_set_rotation(image, static_cast<int32_t>(std::lround(base.rot * 10.f)));
    lv_obj_set_style_opa(image, static_cast<lv_opa_t>(base.opa), 0);
    if (!base.visible) lv_obj_add_flag(image, LV_OBJ_FLAG_HIDDEN);
    /* Take the z-order of the group that was moved into the wrapper. */
    lv_obj_move_to_index(image, pb.index);

    br->wrap = wrap;
    br->image = image;
    br->dirty = false;
    g_bakedRoots[pb.id] = std::move(br);
    return true;
}

static void finalize_pending_bakes() {
    const std::vector<PendingBake> pending = std::move(g_pendingBakes);
    g_pendingBakes.clear();
    for (const auto& pb : pending) {
        if (bake_make(pb)) continue;
        auto it = g_animBase.find(pb.id);
        if (it == g_animBase.end()) continue;
        AnimBase& b = it->second;
        b.isBakedRoot = false;
        b.bakedRoot.clear();
        if (!pb.root) continue;
        if (b.rot != 0.f) {
            lv_obj_set_style_transform_rotation(
                pb.root, static_cast<int32_t>(std::lround(b.rot * 10.f)), 0);
        }
        if (b.scale != 1.f) {
            const int32_t s = static_cast<int32_t>(std::lround(b.scale * 256.f));
            lv_obj_set_style_transform_scale_x(pb.root, s, 0);
            lv_obj_set_style_transform_scale_y(pb.root, s, 0);
        }
        lv_obj_set_style_opa(pb.root, static_cast<lv_opa_t>(b.opa), 0);
    }
}

/* A transformable group inside a canvas. Children use group-local coordinates.
 * The group is one LVGL object: rotating/scaling it transforms the layer that
 * contains its children, so an assembly (a die and its pips) moves as one.
 * Its pivot is group-local and therefore always inside the layer, which avoids
 * the clipping trap individual shapes hit when rotated about a remote point.
 * The outermost animatable group is rendered from a baked snapshot image
 * (finalize_pending_bakes); nested groups stay in the live tree and are baked
 * into that snapshot. */
static lv_obj_t* build_group(const JsonValue& node, lv_obj_t* parent) {
    const int x = shape_px(node.get("x").asFloat());
    const int y = shape_px(node.get("y").asFloat());
    const int w = shape_px(node.get("w").asFloat());
    const int h = shape_px(node.get("h").asFloat());
    lv_obj_t* g = shape_obj(parent, x, y, w > 0 ? w : 1, h > 0 ? h : 1);
    lv_obj_set_layout(g, LV_LAYOUT_NONE);
    lv_obj_set_style_radius(g, 0, 0);
    lv_obj_set_style_pad_all(g, 0, 0);
    lv_obj_set_style_clip_corner(g, false, 0);
    lv_obj_set_scrollbar_mode(g, LV_SCROLLBAR_MODE_OFF);
    lv_obj_add_flag(g, LV_OBJ_FLAG_OVERFLOW_VISIBLE);

    const std::string id = node.get("id").asString();
    const bool animatable = !id.empty();
    const bool bakeRoot = animatable && g_bakeDepth == 0;
    const std::string owning = bakeRoot ? id : g_bakeRootId;

    const float rot = node.get("rot").asFloat(0.f);
    const float scale = node.get("scale").asFloat(1.f);
    if (!bakeRoot) {
        if (rot != 0.f) {
            lv_obj_set_style_transform_rotation(g, static_cast<int32_t>(std::lround(rot * 10.f)), 0);
        }
        if (scale != 1.f) {
            const int32_t s = static_cast<int32_t>(std::lround(scale * 256.f));
            lv_obj_set_style_transform_scale_x(g, s, 0);
            lv_obj_set_style_transform_scale_y(g, s, 0);
        }
    }
    /* Pivot is local to the group; style coordinates are local too. */
    const int pivot_x = shape_px(node.get("px").asFloat(node.get("w").asFloat() / 2.f));
    const int pivot_y = shape_px(node.get("py").asFloat(node.get("h").asFloat() / 2.f));
    lv_obj_set_style_transform_pivot_x(g, pivot_x, 0);
    lv_obj_set_style_transform_pivot_y(g, pivot_y, 0);

    int opa = node.get("opa").asInt(255);
    opa = opa < 0 ? 0 : (opa > 255 ? 255 : opa);
    if (!bakeRoot) lv_obj_set_style_opa(g, static_cast<lv_opa_t>(opa), 0);
    const bool visible = node.get("visible").asBool(true);
    if (!visible) lv_obj_add_flag(g, LV_OBJ_FLAG_HIDDEN);

    if (animatable) {
        if (g_animBase.find(id) != g_animBase.end()) {
            /* Two animatable nodes with one id: the map keeps the last, so the
             * timeline would move one of them and the other would stay put. */
            LV_LOG_WARN("duplicate animatable group id '%s'; only the last is animated",
                        id.c_str());
        }
        AnimBase b;
        b.x = x; b.y = y; b.rot = rot; b.scale = scale; b.opa = opa; b.visible = visible;
        b.pivotX = pivot_x;
        b.pivotY = pivot_y;
        b.applied.opa = opa;
        b.applied.visible = visible;
        b.isBakedRoot = bakeRoot;
        b.bakedRoot = owning;
        g_animBase[id] = b;
        if (bakeRoot) {
            PendingBake pb;
            pb.id = id;
            pb.root = g;
            pb.parent = parent;
            pb.index = lv_obj_get_index(g);
            g_pendingBakes.push_back(pb);
        }
    }

    const JsonValue& children = node.get("children");
    if (children.type == JsonValue::Array) {
        const int savedDepth = g_bakeDepth;
        const std::string savedRoot = g_bakeRootId;
        if (bakeRoot) {
            g_bakeDepth = savedDepth + 1;
            g_bakeRootId = id;
        }
        for (const auto& child : children.arr) build_node(child, g);
        g_bakeDepth = savedDepth;
        g_bakeRootId = savedRoot;
    }
    return g;
}

/* An absolute-coordinate drawing surface: no layout, no padding, no chrome. */
static lv_obj_t* build_canvas(const JsonValue& node, lv_obj_t* parent) {
    const int w = shape_px(node.get("w").asFloat());
    const int h = shape_px(node.get("h").asFloat());
    lv_obj_t* c = lv_obj_create(parent);
    lv_obj_set_pos(c, 0, 0);
    lv_obj_set_size(c, w > 0 ? w : 1, h > 0 ? h : 1);
    lv_obj_set_style_pad_all(c, 0, 0);
    lv_obj_set_style_border_width(c, 0, 0);
    lv_obj_set_style_bg_opa(c, LV_OPA_TRANSP, 0);
    lv_obj_set_style_radius(c, 0, 0);
    lv_obj_set_scrollbar_mode(c, LV_SCROLLBAR_MODE_OFF);
    ui_decorative(c);
    /* A canvas is decorative by default, like every other container. A drawing
     * that should be tappable opts in: shapes are decorative too, so a tap
     * anywhere on the canvas reaches it. */
    if (node.get("clickable").asBool()) {
        lv_obj_add_flag(c, LV_OBJ_FLAG_CLICKABLE);
        lv_obj_add_event_cb(c, ui_node_event, LV_EVENT_CLICKED, nullptr);
    }
    if (node.get("clip").asBool()) {
        lv_obj_set_style_clip_corner(c, true, 0);
        lv_obj_set_style_radius(c, 0, 0);
    }
    /* Children are positioned by their own coordinates, so the canvas must not
     * lay them out. This is the one container the UI kit leaves layout-free. */
    lv_obj_set_layout(c, LV_LAYOUT_NONE);
    return c;
}

/* -------------------------------------------------------------------------- */
/* Node builder                                                               */
/* -------------------------------------------------------------------------- */

static void build_children(const JsonValue& node, lv_obj_t* parent) {
    for (const auto& child : node.arr) {
        build_node(child, parent);
    }
}

static void remember_id(lv_obj_t* obj, const std::string& id) {
    if (obj && !id.empty()) {
        g_nodeIds[obj] = id;
        g_idToNode[id] = obj;
    }
}

static lv_obj_t* build_container(const JsonValue& node, lv_obj_t* parent,
                                 const std::string& type) {
    const bool card = node.get("card").asBool();
    /* Elevated (surface + shadow) reads as a native M3 card on both themes;
     * the dynamic surface-variant tone is too strong for a card fill. */
    lv_obj_t* box = card ? ui_make_m3_card(parent, UI_CARD_ELEVATED)
                         : ui_make_panel(parent);
    lv_obj_set_layout(box, LV_LAYOUT_FLEX);
    lv_obj_set_flex_flow(box, type == "column" ? LV_FLEX_FLOW_COLUMN
                                               : LV_FLEX_FLOW_ROW);
    lv_obj_set_flex_align(box, LV_FLEX_ALIGN_START, LV_FLEX_ALIGN_CENTER,
                          LV_FLEX_ALIGN_CENTER);
    const int gap = ui_dpx(node.get("gap").asInt(8), ui_dpi());
    lv_obj_set_style_pad_row(box, gap, LV_PART_MAIN);
    lv_obj_set_style_pad_column(box, gap, LV_PART_MAIN);
    lv_obj_set_style_pad_all(box, ui_dpx(node.get("pad").asInt(16), ui_dpi()),
                            LV_PART_MAIN);
    /* fill = true stretches a column/row to use the rest of its flex parent.
     * The toolkit's screen body is a growable flex column, so a root column
     * with grow fills the whole content area instead of only the top strip.
     * @breadcrumb BC-050 */
    if (node.get("grow").asBool()) {
        if (lv_obj_is_scrollable(parent)) {
            /* A root in a scrolling body: at least the body's content height,
             * taller when the content needs it, so the body's scroll fallback
             * still works. flex_grow would pin the child to the body and the
             * overflowing rows would be clipped (the reason dense screens
             * stopped scrolling). */
            lv_obj_set_style_min_height(box, LV_PCT(100), 0);
        } else {
            lv_obj_set_flex_grow(box, 1);
        }
        lv_obj_set_width(box, LV_PCT(100));
    }

    const JsonValue& children = node.get("children");
    if (children.type == JsonValue::Array) build_children(children, box);
    return box;
}

static lv_obj_t* build_node(const JsonValue& node, lv_obj_t* parent) {
    const std::string type = node.get("t").asString();
    const std::string id = node.get("id").asString();
    lv_obj_t* obj = nullptr;

    if (type == "column" || type == "row") {
        obj = build_container(node, parent, type);
    } else if (type == "label") {
        obj = ui_make_label(parent, node.get("text").asString().c_str(),
                            node.get("size").asInt(14), ui_palette().text);
        lv_obj_set_width(obj, LV_PCT(100));
        lv_label_set_long_mode(obj, LV_LABEL_LONG_MODE_WRAP);
    } else if (type == "button") {
        const std::string style = node.get("style").asString("filled");
        UiButtonStyle s = UI_BUTTON_FILLED;
        if (style == "tonal")          s = UI_BUTTON_TONAL;
        else if (style == "outlined")  s = UI_BUTTON_OUTLINED;
        else if (style == "text")      s = UI_BUTTON_TEXT;
        obj = ui_make_button(parent, node.get("text").asString().c_str(), s,
                             node.get("danger").asBool());
        if (node.get("fill").asBool()) {
            /* A width of 100% is right in a column, but in a flex ROW it makes
             * the first button consume the whole line and the siblings vanish.
             * In a row, grow equally instead. */
            const lv_flex_flow_t flow = lv_obj_get_style_flex_flow(parent, LV_PART_MAIN);
            const bool in_row = flow == LV_FLEX_FLOW_ROW || flow == LV_FLEX_FLOW_ROW_WRAP ||
                                flow == LV_FLEX_FLOW_ROW_REVERSE ||
                                flow == LV_FLEX_FLOW_ROW_WRAP_REVERSE;
            if (in_row) lv_obj_set_flex_grow(obj, 1);
            else        lv_obj_set_width(obj, LV_PCT(100));
        }
        lv_obj_add_event_cb(obj, ui_node_event, LV_EVENT_CLICKED, nullptr);
    } else if (type == "slider") {
        obj = ui_make_slider(parent, node.get("value").asInt(0));
        /* ui_make_slider grows to fill a row. In a column card that grows the
         * HEIGHT, so the card's content box excludes the track and the slider
         * is clipped by the card's bottom edge. Keep it a fixed-height row. */
        lv_obj_set_flex_grow(obj, 0);
        lv_obj_set_width(obj, LV_PCT(100));
        lv_slider_set_range(obj, node.get("min").asInt(0), node.get("max").asInt(100));
        lv_obj_add_event_cb(obj, ui_node_event, LV_EVENT_VALUE_CHANGED, nullptr);
    } else if (type == "switch") {
        obj = ui_make_switch(parent, node.get("checked").asBool());
        lv_obj_add_event_cb(obj, ui_node_event, LV_EVENT_VALUE_CHANGED, nullptr);
    } else if (type == "checkbox") {
        obj = ui_make_checkbox(parent, node.get("text").asString().c_str());
        if (node.get("checked").asBool()) lv_obj_add_state(obj, LV_STATE_CHECKED);
        lv_obj_add_event_cb(obj, ui_node_event, LV_EVENT_VALUE_CHANGED, nullptr);
    } else if (type == "progress") {
        obj = ui_make_progress(parent, node.get("value").asInt(0));
        /* Same row-vs-column grow trap as the slider above. */
        lv_obj_set_flex_grow(obj, 0);
        lv_obj_set_width(obj, LV_PCT(100));
        lv_bar_set_range(obj, 0, node.get("max").asInt(100));
    } else if (type == "arc") {
        obj = ui_make_arc(parent, node.get("value").asInt(0));
        lv_arc_set_range(obj, 0, node.get("max").asInt(100));
    } else if (type == "dropdown") {
        obj = lv_dropdown_create(parent);
        const JsonValue& opts = node.get("options");
        if (opts.type == JsonValue::Array && !opts.arr.empty()) {
            std::string joined;
            for (size_t i = 0; i < opts.arr.size(); i++) {
                if (i) joined += "\n";
                joined += opts.arr[i].str;
            }
            lv_dropdown_set_options(obj, joined.c_str());
        }
        lv_dropdown_set_selected(obj, node.get("selected").asInt(0));
        lv_obj_set_width(obj, LV_PCT(100));
        /* One source of truth for dropdown styling, including the popup list
         * and its selected row (BC-030). */
        ui_style_dropdown(obj, 14);
        lv_obj_add_event_cb(obj, ui_node_event, LV_EVENT_VALUE_CHANGED, nullptr);
    } else if (type == "divider") {
        obj = ui_make_divider(parent);
    } else if (type == "spacer") {
        obj = ui_make_spacer(parent, UI_SPACE_MD);
        if (node.get("grow").asBool()) {
            /* A grow spacer starts at 1px and absorbs the parent's free space
             * along its main axis, pushing later children to the far end. */
            lv_obj_set_size(obj, 1, 1);
            lv_obj_set_flex_grow(obj, 1);
        } else {
            lv_obj_set_size(obj, ui_dpx(node.get("size").asInt(16), ui_dpi()),
                            ui_dpx(node.get("size").asInt(16), ui_dpi()));
        }
    } else if (type == "canvas") {
        obj = build_canvas(node, parent);
        const JsonValue& children = node.get("children");
        if (children.type == JsonValue::Array) build_children(children, obj);
    } else if (type == "group") {
        obj = build_group(node, parent);
    } else {
        /* Drawing shapes: circle, rect, line, arcshape, polygon, text. */
        obj = build_shape(parent, node, type);
    }

    remember_id(obj, id);
    return obj;
}

/* -------------------------------------------------------------------------- */
/* Node updates from Kotlin                                                   */
/* -------------------------------------------------------------------------- */

static void apply_update(lv_obj_t* obj, const JsonValue& v) {
    if (!obj) return;

    const JsonValue& text = v.get("text");
    if (text.type == JsonValue::String) {
        if (lv_obj_check_type(obj, &lv_label_class)) {
            lv_label_set_text(obj, text.str.c_str());
        } else if (lv_obj_check_type(obj, &lv_button_class)) {
            lv_obj_t* lbl = lv_obj_get_child(obj, 0);
            if (lbl && lv_obj_check_type(lbl, &lv_label_class)) {
                lv_label_set_text(lbl, text.str.c_str());
            }
        } else if (lv_obj_check_type(obj, &lv_checkbox_class)) {
            lv_checkbox_set_text(obj, text.str.c_str());
        }
    }

    const JsonValue& value = v.get("value");
    if (value.type == JsonValue::Number) {
        if (lv_obj_check_type(obj, &lv_slider_class)) {
            lv_slider_set_value(obj, static_cast<int>(value.num), LV_ANIM_OFF);
        } else if (lv_obj_check_type(obj, &lv_bar_class)) {
            lv_bar_set_value(obj, static_cast<int>(value.num), LV_ANIM_OFF);
        } else if (lv_obj_check_type(obj, &lv_arc_class)) {
            lv_arc_set_value(obj, static_cast<int>(value.num));
        }
    }

    const JsonValue& checked = v.get("checked");
    if (checked.type == JsonValue::Bool &&
        (lv_obj_check_type(obj, &lv_switch_class) ||
         lv_obj_check_type(obj, &lv_checkbox_class))) {
        if (checked.b) lv_obj_add_state(obj, LV_STATE_CHECKED);
        else          lv_obj_clear_state(obj, LV_STATE_CHECKED);
    }

    const JsonValue& visible = v.get("visible");
    if (visible.type == JsonValue::Bool) {
        if (visible.b) lv_obj_clear_flag(obj, LV_OBJ_FLAG_HIDDEN);
        else           lv_obj_add_flag(obj, LV_OBJ_FLAG_HIDDEN);
    }

    /* A label's colour, so a weekend day can be told from a weekday without
     * rebuilding the screen. */
    const JsonValue& color = v.get("c");
    if (color.type == JsonValue::Number && lv_obj_check_type(obj, &lv_label_class)) {
        lv_obj_set_style_text_color(obj, to_lv_color(static_cast<int>(color.asInt(0))), 0);
    }

    /* Drawing shapes only: rotate or rescale about the pivot set at build time.
     * The pivot is re-derived from the object's own position, so an update does
     * not need to carry it. */
    if (v.get("rot").type == JsonValue::Number ||
        v.get("scale").type == JsonValue::Number ||
        v.get("px").type == JsonValue::Number ||
        v.get("py").type == JsonValue::Number) {
        apply_transform(obj, v);
    }
}

/* -------------------------------------------------------------------------- */
/* Native animation timelines                                                 */
/* -------------------------------------------------------------------------- */
/*
 * A timeline is data sent once from Kotlin. An LVGL timer on the render thread
 * advances it, applies the interpolated properties to real LVGL objects and
 * emits "animEnd" after the final frame. There is no per-frame JNI traffic.
 * Supported targets are canvas groups; translation offsets are dp relative to
 * the built position and rotation/scale/opacity are absolute values.
 *
 * @breadcrumb BC-049
 * @breadcrumb BC-054
 * @breadcrumb BC-055
 */

static float ease_anim(AnimEase e, float t) {
    t = t < 0.f ? 0.f : (t > 1.f ? 1.f : t);
    switch (e) {
        case AnimEase::LINEAR:
            return t;
        case AnimEase::OUT_QUAD:
            return 1.f - (1.f - t) * (1.f - t);
        case AnimEase::IN_OUT_SINE:
            return -(std::cos(3.14159265f * t) - 1.f) / 2.f;
        case AnimEase::OUT_BACK: {
            const float c1 = 1.70158f;
            const float u = t - 1.f;
            return 1.f + (c1 + 1.f) * u * u * u + c1 * u * u;
        }
        case AnimEase::OUT_BOUNCE: {
            const float n1 = 7.5625f, d1 = 2.75f;
            if (t < 1.f / d1) return n1 * t * t;
            if (t < 2.f / d1) { t -= 1.5f / d1; return n1 * t * t + 0.75f; }
            if (t < 2.5f / d1) { t -= 2.25f / d1; return n1 * t * t + 0.9375f; }
            t -= 2.625f / d1;
            return n1 * t * t + 0.984375f;
        }
        case AnimEase::OUT_CUBIC:
        default: {
            const float u = 1.f - t;
            return 1.f - u * u * u;
        }
    }
}

/* Live path: the LVGL group object carries style transforms, so LVGL layers
 * its children per frame. Used when baked rendering is unavailable or a
 * timeline animates a nested descendant's transform. [BC-054] */
static void apply_live_state(lv_obj_t* obj, AnimBase& base, const AnimNodeState& st, bool force) {
    if (!obj) return;
    AnimNodeState& last = base.applied;
    if (force || st.dx != last.dx || st.dy != last.dy) {
        lv_obj_set_pos(obj, base.x + shape_px(st.dx), base.y + shape_px(st.dy));
        last.dx = st.dx;
        last.dy = st.dy;
    }
    if (force || st.rot != last.rot) {
        lv_obj_set_style_transform_rotation(
            obj, static_cast<int32_t>(std::lround((base.rot + st.rot) * 10.f)), 0);
        last.rot = st.rot;
    }
    if (force || st.scale != last.scale) {
        const float sc = base.scale * st.scale;
        const int32_t s = static_cast<int32_t>(std::lround(sc * 256.f));
        lv_obj_set_style_transform_scale_x(obj, s, 0);
        lv_obj_set_style_transform_scale_y(obj, s, 0);
        last.scale = st.scale;
    }
    const int opa = st.opa < 0 ? 0 : (st.opa > 255 ? 255 : st.opa);
    if (force || opa != last.opa) {
        lv_obj_set_style_opa(obj, static_cast<lv_opa_t>(opa), 0);
        last.opa = opa;
    }
    const bool vis = st.visible && (base.scale * st.scale) > 0.f;
    if (force || vis != last.visible) {
        if (vis) lv_obj_clear_flag(obj, LV_OBJ_FLAG_HIDDEN);
        else     lv_obj_add_flag(obj, LV_OBJ_FLAG_HIDDEN);
        last.visible = vis;
    }
    base.appliedValid = true;
}

/* Baked path: the cached bitmap is drawn by the lv_image widget, which
 * transforms the image directly in software instead of layering the group's
 * children for every frame. [BC-055] */
static void apply_baked_state(BakedRoot* br, AnimBase& base, const AnimNodeState& st) {
    lv_obj_t* img = br ? br->image : nullptr;
    if (!img) return;
    const bool force = !base.appliedValid;
    AnimNodeState& last = base.applied;
    if (force || st.dx != last.dx || st.dy != last.dy) {
        lv_obj_set_pos(img, base.x + shape_px(st.dx), base.y + shape_px(st.dy));
        last.dx = st.dx;
        last.dy = st.dy;
    }
    if (force || st.rot != last.rot) {
        lv_image_set_rotation(img, static_cast<int32_t>(std::lround((base.rot + st.rot) * 10.f)));
        last.rot = st.rot;
    }
    const float applied_scale = base.scale * st.scale;
    if (force || st.scale != last.scale) {
        int32_t s = static_cast<int32_t>(std::lround(applied_scale * 256.f));
        if (s < 1) s = 1;
        lv_image_set_scale(img, static_cast<uint32_t>(s));
        last.scale = st.scale;
    }
    const int opa = st.opa < 0 ? 0 : (st.opa > 255 ? 255 : st.opa);
    if (force || opa != last.opa) {
        lv_obj_set_style_opa(img, static_cast<lv_opa_t>(opa), 0);
        last.opa = opa;
    }
    const bool vis = st.visible && applied_scale > 0.f;
    if (force || vis != last.visible) {
        if (vis) lv_obj_clear_flag(img, LV_OBJ_FLAG_HIDDEN);
        else     lv_obj_add_flag(img, LV_OBJ_FLAG_HIDDEN);
        last.visible = vis;
    }
    base.appliedValid = true;
}

static void apply_anim_state(lv_obj_t* obj, AnimBase& base, const AnimNodeState& st) {
    if (!base.bakedRoot.empty()) {
        auto br_it = g_bakedRoots.find(base.bakedRoot);
        if (br_it != g_bakedRoots.end() && br_it->second && !br_it->second->live) {
            BakedRoot* br = br_it->second.get();
            if (base.isBakedRoot) {
                apply_baked_state(br, base, st);
                return;
            }
            /* A descendant of a baked root can only toggle visibility in
             * place; the enclosing snapshot is refreshed once per change. */
            const bool force = !base.appliedValid;
            bool changed = false;
            if (force || st.visible != base.applied.visible) {
                if (!obj) return;
                if (st.visible) lv_obj_clear_flag(obj, LV_OBJ_FLAG_HIDDEN);
                else            lv_obj_add_flag(obj, LV_OBJ_FLAG_HIDDEN);
                base.applied.visible = st.visible;
                base.appliedValid = true;
                changed = true;
            }
            if (changed) br->dirty = true;
            return;
        }
    }
    apply_live_state(obj, base, st, !base.appliedValid);
}

/* Re-snapshots every baked root whose nested visibility changed. */
static void flush_dirty_bakes() {
    for (auto& kv : g_bakedRoots) {
        BakedRoot* br = kv.second.get();
        if (!br || br->live || !br->dirty || !br->buf || !br->root) continue;
        br->dirty = false;
        lv_draw_buf_clear(br->buf, NULL);
        if (lv_snapshot_take_to_draw_buf(br->root, LV_COLOR_FORMAT_ARGB8888, br->buf) != LV_RESULT_OK) {
            LV_LOG_WARN("baked group '%s': snapshot refresh failed", br->id.c_str());
            continue;
        }
        if (br->image) lv_obj_invalidate(br->image);
    }
}

/* Gives up on the cache for one root: the live group tree is shown again and
 * every node under it must be written on the next apply. */
static void unbake_root(BakedRoot* br) {
    if (!br || br->live) return;
    br->live = true;
    br->dirty = false;
    if (br->image) {
        lv_obj_delete(br->image);
        br->image = nullptr;
    }
    if (br->wrap) lv_obj_clear_flag(br->wrap, LV_OBJ_FLAG_HIDDEN);
    if (br->buf) {
        lv_draw_buf_destroy(br->buf);
        br->buf = nullptr;
    }
    for (auto& kv : g_animBase) {
        if (kv.second.bakedRoot == br->id) kv.second.appliedValid = false;
    }
}

/* Applies the timeline at [elapsed] ms. At the final frame this is called with
 * elapsed == duration so every track lands on its exact end value. */
static void apply_timeline_at(NativeTimeline& tl, uint32_t elapsed, bool final_frame) {
    std::map<std::string, AnimNodeState> states;
    for (const auto& tr : tl.tracks) {
        if (tr.node.empty()) continue;
        auto base_it = g_animBase.find(tr.node);
        if (base_it == g_animBase.end()) continue;
        const auto inserted = states.emplace(tr.node, AnimNodeState{});
        if (inserted.second) {
            inserted.first->second.opa = base_it->second.opa;
            inserted.first->second.visible = base_it->second.visible;
        }
        auto& st = inserted.first->second;
        const int start = tr.start_ms < 0 ? 0 : tr.start_ms;
        if (!final_frame && elapsed < static_cast<uint32_t>(start)) continue;
        float p = 1.f;
        if (tr.duration_ms > 0 && !final_frame) {
            const uint32_t rel = elapsed - static_cast<uint32_t>(start);
            p = static_cast<float>(rel) / static_cast<float>(tr.duration_ms);
            if (p > 1.f) p = 1.f;
        }
        const float e = (tr.prop == AnimProp::VIS) ? p : ease_anim(tr.ease, p);
        const float value = (tr.prop == AnimProp::VIS) ? tr.to : (tr.from + (tr.to - tr.from) * e);
        switch (tr.prop) {
            case AnimProp::X: st.dx = value; break;
            case AnimProp::Y: st.dy = value; break;
            case AnimProp::ROT: st.rot = value; break;
            case AnimProp::SCALE: st.scale = value; break;
            case AnimProp::OPA: st.opa = static_cast<int>(std::lround(value)); break;
            case AnimProp::VIS:
                /* Discrete: the switch happens as soon as the track's start is reached. */
                st.visible = tr.to > 0.5f;
                break;
        }
    }
    for (auto& kv : states) {
        auto base_it = g_animBase.find(kv.first);
        auto obj_it = g_idToNode.find(kv.first);
        if (base_it == g_animBase.end() || obj_it == g_idToNode.end()) continue;
        apply_anim_state(obj_it->second, base_it->second, kv.second);
    }
    flush_dirty_bakes();
}

/* Resets every animatable node to its built state before a new timeline. */
static void reset_anim_nodes() {
    for (auto& kv : g_animBase) {
        auto obj_it = g_idToNode.find(kv.first);
        if (obj_it == g_idToNode.end()) continue;
        AnimNodeState base;
        base.opa = kv.second.opa;
        base.visible = kv.second.visible;
        apply_anim_state(obj_it->second, kv.second, base);
    }
    flush_dirty_bakes();
}

static void timeline_timer_cb(lv_timer_t* timer) {
    auto* tl = static_cast<NativeTimeline*>(lv_timer_get_user_data(timer));
    if (!tl || g_timelines.empty()) return;
    const uint32_t elapsed = lv_tick_elaps(tl->start_tick);
    if (elapsed >= static_cast<uint32_t>(tl->duration_ms) || tl->duration_ms <= 0) {
        apply_timeline_at(*tl, static_cast<uint32_t>(tl->duration_ms), true);
        const int screen_id = tl->screen_id;
        const std::string tag = tl->tag;
        /* Detach before emitting: the app may start the next timeline from the
         * completion callback, and this object must no longer be in the list. */
        for (auto it = g_timelines.begin(); it != g_timelines.end(); ++it) {
            if (it->get() == tl) {
                lv_timer_delete((*it)->timer);
                (*it)->timer = nullptr;
                g_timelines.erase(it);
                break;
            }
        }
        ui_emit_event(screen_id, tag.c_str(), "animEnd", 0);
        return;
    }
    apply_timeline_at(*tl, elapsed, false);
}

static AnimProp parse_anim_prop(const std::string& p, bool& ok) {
    ok = true;
    if (p == "x") return AnimProp::X;
    if (p == "y") return AnimProp::Y;
    if (p == "rot") return AnimProp::ROT;
    if (p == "scale") return AnimProp::SCALE;
    if (p == "opa") return AnimProp::OPA;
    if (p == "vis") return AnimProp::VIS;
    ok = false;
    return AnimProp::X;
}

static AnimEase parse_anim_ease(const std::string& e) {
    if (e == "linear") return AnimEase::LINEAR;
    if (e == "outQuad") return AnimEase::OUT_QUAD;
    if (e == "inOutSine") return AnimEase::IN_OUT_SINE;
    if (e == "outBack") return AnimEase::OUT_BACK;
    if (e == "outBounce") return AnimEase::OUT_BOUNCE;
    return AnimEase::OUT_CUBIC;
}

static void cancel_timeline_for(int screen_id) {
    for (auto it = g_timelines.begin(); it != g_timelines.end();) {
        if ((*it)->screen_id == screen_id) {
            const std::string tag = (*it)->tag;
            if ((*it)->timer) lv_timer_delete((*it)->timer);
            it = g_timelines.erase(it);
            /* Explicit replacement/cancel is observable; teardown cancels are
             * silent so a rebuilt or left screen never receives stale events. */
            ui_emit_event(screen_id, tag.c_str(), "animCancel", 0);
        } else {
            ++it;
        }
    }
}

static void play_timeline_impl(int screen_id, const char* json) {
    if (screen_id != g_currentAppScreen || !json) return;
    JsonParser parser(json);
    const JsonValue root = parser.parse();
    if (root.type != JsonValue::Object) return;

    cancel_timeline_for(screen_id);

    auto tl = std::make_unique<NativeTimeline>();
    tl->screen_id = screen_id;
    tl->tag = root.get("tag").asString("");
    tl->duration_ms = static_cast<int>(root.get("duration").asInt(0));
    if (tl->duration_ms < 0) tl->duration_ms = 0;

    const JsonValue& tracks = root.get("tracks");
    if (tracks.type == JsonValue::Array) {
        for (const auto& t : tracks.arr) {
            if (t.type != JsonValue::Object) continue;
            AnimTrack tr;
            tr.node = t.get("node").asString("");
            bool ok = false;
            tr.prop = parse_anim_prop(t.get("prop").asString(""), ok);
            if (!ok || tr.node.empty()) continue;
            if (g_animBase.find(tr.node) == g_animBase.end() ||
                g_idToNode.find(tr.node) == g_idToNode.end()) continue;
            tr.from = t.get("from").asFloat(0.f);
            tr.to = t.get("to").asFloat(0.f);
            tr.start_ms = static_cast<int>(t.get("start").asInt(0));
            tr.duration_ms = static_cast<int>(t.get("dur").asInt(0));
            if (tr.start_ms < 0) tr.start_ms = 0;
            if (tr.duration_ms < 0) tr.duration_ms = 0;
            tr.ease = parse_anim_ease(t.get("ease").asString("outCubic"));
            tl->tracks.push_back(std::move(tr));
        }
    }
    /* A baked root serves its own transforms and descendant visibility from
     * the cached bitmap; a transform or opacity track on a descendant needs
     * the live layer tree, so that root falls back once, before resetting. */
    for (const auto& tr : tl->tracks) {
        if (tr.prop == AnimProp::VIS) continue;
        auto base_it = g_animBase.find(tr.node);
        if (base_it == g_animBase.end()) continue;
        const AnimBase& b = base_it->second;
        if (b.bakedRoot.empty() || b.isBakedRoot) continue;
        auto br_it = g_bakedRoots.find(b.bakedRoot);
        if (br_it != g_bakedRoots.end()) unbake_root(br_it->second.get());
    }
    reset_anim_nodes();

    if (tl->tracks.empty()) {
        ui_emit_event(screen_id, tl->tag.c_str(), "animEnd", 0);
        return;
    }

    /* Reduced motion: the ROM animator duration scale is 0 ("remove
     * animations"). Land on the final frame and emit one completion event
     * instead of ticking a timer the user asked not to watch. */
    if (!(lvgl_anim::motion_config().animator_scale > 0.f)) {
        apply_timeline_at(*tl, static_cast<uint32_t>(tl->duration_ms), true);
        ui_emit_event(screen_id, tl->tag.c_str(), "animEnd", 0);
        return;
    }

    tl->start_tick = lv_tick_get();
    NativeTimeline* raw = tl.get();
    g_timelines.push_back(std::move(tl));
    raw->timer = lv_timer_create(timeline_timer_cb, 10, raw);
    lv_timer_ready(raw->timer);
}

} /* namespace */

void ui_update_node(int screen_id, const char* node_id, const char* json) {
    if (screen_id != g_currentAppScreen || !node_id || !json) return;
    auto it = g_idToNode.find(node_id);
    if (it == g_idToNode.end()) return;
    JsonParser parser(json);
    apply_update(it->second, parser.parse());
}

void ui_play_timeline(int screen_id, const char* json) {
    play_timeline_impl(screen_id, json);
}

lv_obj_t* ui_test_node(const char* id) {
    if (!id || !*id) return nullptr;
    auto br_it = g_bakedRoots.find(id);
    if (br_it != g_bakedRoots.end() && br_it->second && !br_it->second->live &&
        br_it->second->image) {
        return br_it->second->image;
    }
    auto it = g_idToNode.find(id);
    return it == g_idToNode.end() ? nullptr : it->second;
}

lv_obj_t* ui_test_source_node(const char* id) {
    if (!id || !*id) return nullptr;
    auto it = g_idToNode.find(id);
    return it == g_idToNode.end() ? nullptr : it->second;
}

void ui_cancel_timelines(int screen_id) {
    /* Explicit cancellation of THIS screen's timeline notifies the app; callers
     * that are tearing the screen down use the silent path in
     * ui_build_app_screen / ui_reset_app_screen instead. Another screen's
     * timeline is left alone (it cannot be running on the built screen, but the
     * API contract is per screen). */
    cancel_timeline_for(screen_id);
}

/* -------------------------------------------------------------------------- */
/* Public entry                                                               */
/* -------------------------------------------------------------------------- */

bool ui_build_app_screen(int screen_id, int dpi) {
    AppScreen spec;
    {
        std::lock_guard<std::mutex> lock(g_registryMutex);
        auto it = g_appScreens.find(screen_id);
        if (it == g_appScreens.end()) return false;
        spec = it->second;
    }

    cancel_timelines_silent();
    g_currentAppScreen = screen_id;
    g_nodeIds.clear();
    g_idToNode.clear();
    g_animBase.clear();
    clear_baked_roots();

    lv_obj_t* screen = ui_begin_screen(dpi);

    /* A full-bleed screen has no status bar and no app bar: the content is the
     * whole screen; fixed-size content (a canvas) is centred on both axes, while a
   * text column fills the width within a small gutter. That is what a watch face, a game
     * board or a camera viewfinder needs, and the scaffold would inset it. */
    lv_obj_t* body = screen;
    if (spec.full_bleed) {
        lv_obj_set_flex_align(screen, LV_FLEX_ALIGN_CENTER, LV_FLEX_ALIGN_CENTER,
                              LV_FLEX_ALIGN_CENTER);
    } else {
        body = ui_make_scaffold(screen, spec.title.c_str(), spec.show_back).body;
    }

    JsonParser parser(spec.json);
    const JsonValue root = parser.parse();
    if (root.type == JsonValue::Array) {
        build_children(root, body);
    } else if (root.type == JsonValue::Object) {
        build_node(root, body);
    }

    if (spec.full_bleed) {
        /* Full-bleed content has no chrome. Cap a root child at the screen
         * width minus a gutter so a text block wraps at the screen edge
         * instead of running past it (a 640x960@240dpi screen clipped the
         * first glyph of "No chrome"). A drawing with an explicit size (a
         * canvas) is under the cap and is centred as authored. */
        const int gutter = ui_dpx(16, dpi);
        const int max_w = LV_HOR_RES - gutter * 2;
        if (max_w > 0) {
            const uint32_t children = lv_obj_get_child_count(screen);
            for (uint32_t i = 0; i < children; i++) {
                lv_obj_set_style_max_width(lv_obj_get_child(screen, i), max_w, 0);
            }
        }
    }

    /* Layout first so every group has final coordinates, then bake the
     * animatable roots once into their cached snapshot images. [BC-055] */
    if (!g_pendingBakes.empty()) {
        lv_obj_update_layout(screen);
        finalize_pending_bakes();
    }
    return true;
}

} /* namespace lvgl_android */

#if defined(__clang__) || defined(__GNUC__)
#pragma GCC diagnostic pop
#endif
