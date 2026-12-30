#!/usr/bin/env pwsh
# Performance logs for v1.4.2 (F22Pro, Android 14 / API 34, 640x960 @ 240 dpi).
#
# Measured with the v1.4.2 release APK, 60 s per screen after a 15 s settle.
#
# - `*.log` + `summary.json`: the five-screen pass. The drawing log in this
#   folder is from *before* the monitor's stall rule landed, so its maximum
#   (5623 ms) is the screen build, not a frame time.
# - `drawing-rerun/`: the drawing screen re-measured after the stall rule; its
#   numbers (16 / 13 / 33 ms, 0 stalls) are the ones in docs/performance.md §2.
#
# The same layout applies to the v1.4.1 Z2465N logs in ../v141/perf/.
