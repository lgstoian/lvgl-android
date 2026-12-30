# Copyright (c) 2026 LVGL Android Framework Contributors
# SPDX-License-Identifier: MIT
#
# App-specific R8 rules.
#
# The LVGL Android Framework ships its own consumer rules
# (lvgl-android/consumer-rules.pro), which AGP applies to every app that depends
# on it: the JNI entry points and the public classes native code looks up by
# name are kept. Add only rules for your own reflection and serialisation here.

# Example: keep a class instantiated by name from a plugin manifest.
# -keep class com.example.lvglapp.MyPlugin { *; }
