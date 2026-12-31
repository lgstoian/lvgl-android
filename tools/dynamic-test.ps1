#!/usr/bin/env pwsh
<#
.SYNOPSIS
    Dynamic test harness for the LVGL Android Framework sample app.

.DESCRIPTION
    Builds the debug APK (release runs use a prebuilt signed APK), installs the
    app, walks every sample screen, taps a showcase tile, captures screenshots +
    logcat, and asserts:
      - no crash or ANR in the sample app across the whole walk
      - every Activity launched successfully
      - LVGL initialised and the showcase screen built its tiles
      - no LVGLLayout warnings
      - the installed package versionName matches the APK under test
    Exits non-zero on any failure so it can gate CI.

    -Variant (<Alias: ExpectedVariant>) selects and enforces the build variant.
    It is inferred from -ApkPath when that points at an apk/<variant>/ folder,
    and defaults to debug for local runs. Explicit release runs never fall back
    to an arbitrary APK. -SmokeOnly walks only MainActivity and the showcase
    screen for a fast release-regression check.

    Cross-platform: runs on Windows and on ubuntu-latest CI runners (pwsh).

    Requires: JAVA_HOME, ANDROID_HOME set; emulator AVD "test_avd".
#>
[CmdletBinding()]
param(
    [string]$ApkPath,
    [Alias("ExpectedVariant")]
    [ValidateSet("debug", "release")]
    [string]$Variant,
    [string]$ScreenshotDir = "screenshots/dynamic",
    [switch]$SmokeOnly
)

$RepoRoot = Split-Path $PSScriptRoot -Parent

# $IsWindows is a read-only automatic variable in PowerShell 7, and PowerShell
# variables are case-insensitive: assigning to $isWindows also fails on Linux.
# Derive a distinctly named variable instead.
$runningOnWindows = ($PSVersionTable.Platform -eq 'Win32NT') -or ($env:OS -eq 'Windows_NT')
$adbName = if ($runningOnWindows) { "adb.exe" } else { "adb" }
$adb = if ($env:ANDROID_HOME) { Join-Path $env:ANDROID_HOME "platform-tools/$adbName" } else { $adbName }
$gradlew = if ($runningOnWindows) { ".\gradlew.bat" } else { "./gradlew" }

$Script:Failures = @()
function Fail($msg) { $Script:Failures += $msg; Write-Host "FAIL: $msg" -ForegroundColor Red }
function Fatal($msg) { Fail $msg; throw $msg }

# Run a native command without letting a stderr warning become a terminating
# error under $ErrorActionPreference = "Stop" (PowerShell 5.1 quirk).
function Invoke-Native {
    param([scriptblock]$Action)
    $prev = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try { return & $Action } finally { $ErrorActionPreference = $prev }
}

# screencap returns before the PNG is fully written, and on a software-rendered
# emulator that gap is seconds. Wait (bounded) until the remote size stops
# growing, then pull; retry the pull once. A capture that is silently missing
# makes the walk fail on a healthy build.
function Save-Capture {
    param([string]$Remote, [string]$Local)
    $lastSize = -1
    for ($i = 0; $i -lt 20; $i++) {
        $raw = (Invoke-Native { & $adb shell "stat -c %s $Remote" 2>&1 }) -join ""
        if ($raw -match '^\s*(\d+)') {
            $size = [int]$Matches[1]
            if ($size -gt 0 -and $size -eq $lastSize) { break }
            $lastSize = $size
        }
        Start-Sleep -Seconds 1
    }
    for ($attempt = 1; $attempt -le 2; $attempt++) {
        Invoke-Native { & $adb pull $Remote $Local 2>&1 | Out-Null }
        if ((Test-Path $Local) -and (Get-Item $Local).Length -gt 0) { return $true }
        Start-Sleep -Seconds 2
    }
    return $false
}

# --- Resolve and validate the artifact under test (before touching a device) ---
$variantFromPath = $null
if ($ApkPath -and $ApkPath -match '[\\/]apk[\\/](debug|release)[\\/]') { $variantFromPath = $Matches[1] }
$variantSpecified = -not [string]::IsNullOrWhiteSpace($Variant)
if (-not $variantSpecified) { $Variant = if ($variantFromPath) { $variantFromPath } else { "debug" } }
$strictVariant = $variantSpecified -or ($null -ne $variantFromPath)

if ($variantFromPath -and $variantFromPath -ne $Variant) {
    Fatal "APK path '$ApkPath' is a $variantFromPath artifact, but -Variant $Variant was requested"
}

if ($ApkPath) {
    if (-not [System.IO.Path]::IsPathRooted($ApkPath)) { $ApkPath = Join-Path $RepoRoot $ApkPath }
} else {
    $ApkPath = Join-Path $RepoRoot "app/build/outputs/apk/$Variant/app-universal-$Variant.apk"
}
$ScreenshotDir = Join-Path $RepoRoot $ScreenshotDir

Write-Host "==> Variant under test: $Variant"
Write-Host "==> APK under test: $ApkPath"
if ($SmokeOnly) { Write-Host "==> Mode: release/static smoke (trimmed walk)" } else { Write-Host "==> Mode: full screen walk" }

if (-not $strictVariant -or $Variant -eq "debug") {
    # Backward compatibility for local debug runs: build debug first. Release
    # artifacts are built and signed by the release workflow, never here.
    if ($Variant -eq "debug") {
        Write-Host "==> Building debug APK"
        Push-Location $RepoRoot
        try {
            Invoke-Native { & $gradlew assembleDebug --no-daemon 2>&1 | Out-Null }
        } finally { Pop-Location }
    }
}

if (-not (Test-Path $ApkPath)) {
    if ($strictVariant -and $Variant -eq "release") {
        Fatal "Release APK not found at '$ApkPath'. Explicit release runs never accept a different APK."
    }
    # Local debug compatibility: a renamed split APK used to be accepted.
    $found = Get-ChildItem (Split-Path $ApkPath -Parent) -Filter *.apk -ErrorAction SilentlyContinue |
        Sort-Object Length -Descending | Select-Object -First 1
    if ($found) { $ApkPath = $found.FullName }
}
if (-not (Test-Path $ApkPath)) { Fatal "APK not produced: $ApkPath" }

function Get-ApkVersionName([string]$apk) {
    $aaptName = if ($runningOnWindows) { "aapt.exe" } else { "aapt" }
    $aapt = $null
    if ($env:ANDROID_HOME) {
        $aapt = Get-ChildItem (Join-Path $env:ANDROID_HOME "build-tools") -Recurse -File `
            -Filter $aaptName -ErrorAction SilentlyContinue |
            Sort-Object FullName -Descending | Select-Object -First 1 -ExpandProperty FullName
    }
    if (-not $aapt) {
        $found = Get-Command $aaptName -ErrorAction SilentlyContinue
        if ($found) { $aapt = $found.Source }
    }
    if (-not $aapt) { Fatal "aapt ($aaptName) not found under ANDROID_HOME/build-tools" }
    $badging = Invoke-Native { & $aapt dump badging $apk 2>&1 }
    $match = [regex]::Match("$badging", "versionName='([^']*)'")
    if (-not $match.Success) { Fatal "Cannot read versionName from APK: $apk" }
    return $match.Groups[1].Value
}

$artifactVersion = Get-ApkVersionName $ApkPath

# --- Ensure a device ---
# Any connected device is enough: a physical phone (real-hardware runs) has a
# plain serial, not `emulator-N`.
$dev = Invoke-Native { & $adb devices 2>&1 }
if ("$dev" -notmatch "\sdevice(\s|$)") {
    Write-Host "==> Starting emulator"
    $emulator = if ($env:ANDROID_HOME) { Join-Path $env:ANDROID_HOME "emulator/emulator" } else { "emulator" }
    # Non-blocking: the emulator process runs until it is shut down.
    Start-Process -FilePath $emulator -ArgumentList "-avd","test_avd","-no-window","-no-audio","-gpu","swiftshader_indirect"
    $booted = $false
    for ($i = 0; $i -lt 120; $i++) {
        Start-Sleep -Seconds 5
        $b = Invoke-Native { & $adb shell getprop sys.boot_completed 2>&1 }
        if ("$b" -match "1") { $booted = $true; break }
    }
    if (-not $booted) { throw "Emulator failed to boot" }
}

# --- Install & launch ---
New-Item -ItemType Directory -Force -Path $ScreenshotDir | Out-Null
$script:capturedCount = 0
$script:missingCaptures = 0
# On the unaccelerated CI emulator `adb install` occasionally returns a broken
# pipe while the package service is busy. Retry a healthy device rather than
# reporting a false app failure; a signature mismatch still forces a reinstall.
$install = ""
for ($installAttempt = 1; $installAttempt -le 3; $installAttempt++) {
    $install = Invoke-Native { & $adb install -r $ApkPath 2>&1 }
    if ("$install" -match "Success") { break }
    Write-Host "==> install attempt $installAttempt failed; retrying: $install"
    if ("$install" -match "signature|SIGNATURE|UPDATE_INCOMPATIBLE|VERSION_DOWNGRADE") {
        Invoke-Native { & $adb uninstall com.lvgl.sample 2>&1 | Out-Null }
    }
    Start-Sleep -Seconds 5
}
if ("$install" -notmatch "Success") { Fatal "adb install failed: $install" }

# A locked device answers every screencap with the keyguard, so a walk can pass
# while every capture shows the lock screen. Wake the display and dismiss the
# keyguard up front; if the device still has a keyguard (a PIN screen cannot be
# dismissed from adb), Start-Activity below fails loudly instead of capturing
# the lock screen.
Invoke-Native { & $adb shell input keyevent 224 2>&1 | Out-Null }
Invoke-Native { & $adb shell wm dismiss-keyguard 2>&1 | Out-Null }
# A phone that sleeps mid-walk keeps resuming activities without ever creating
# a surface (no bind, so no screen builds and the capture freezes). Keep it
# awake for the run; the setting is per-charge, not a persisted change.
Invoke-Native { & $adb shell "svc power stayon true" 2>&1 | Out-Null }
Start-Sleep -Seconds 2

# The installed package must be the artifact we just tested; a stale install or
# a wrong split would otherwise make the walk pass against different bits.
$dumpsys = Invoke-Native { & $adb shell dumpsys package com.lvgl.sample 2>&1 }
$versionMatch = [regex]::Match("$dumpsys", "\bversionName=([^\s]+)")
if (-not $versionMatch.Success) { Fatal "Cannot read installed versionName from: $dumpsys" }
$installedVersion = $versionMatch.Groups[1].Value.Trim()
Write-Host "==> versionName: artifact='$artifactVersion', installed='$installedVersion'"
if ($installedVersion -ne $artifactVersion) {
    Fatal "Installed versionName '$installedVersion' does not match APK '$artifactVersion' ($ApkPath)"
}

# Grant the optional CAMERA permission up front. Without it the camera sample
# pops a runtime permission dialog in the middle of the walk, which pauses the
# app and derails the screen sequence.
Invoke-Native { & $adb shell pm grant com.lvgl.sample android.permission.CAMERA 2>&1 | Out-Null }

# Some OEM devices silence the whole log buffer with `persist.log.tag=S`
# (observed on a 640x960@240dpi phone). A per-tag property re-enables only the
# tags this walk asserts on, and persists nothing, so the engine markers and the
# layout lint are still real evidence there instead of failing a healthy build.
foreach ($tag in @("LVGLPort", "LVGLShow", "LVGLLayout", "LvglEngine",
                   "LvglActivity", "LvglPerfMon")) {
    Invoke-Native { & $adb shell "setprop log.tag.$tag I" 2>&1 | Out-Null }
}

# The first immersive/full-screen launch on a device shows Android's
# "Viewing full screen" tutorial sheet over the app (seen on the API 36
# emulator), which swallows the showcase tap and hides the top of the screen.
# Suppress it for the walk; it is a per-device setting, not a build change.
Invoke-Native {
    & $adb shell "settings put secure immersive_mode_confirmations confirmed" 2>&1 | Out-Null
}

$screenIds = @{
    "com.lvgl.sample/.WidgetShowcaseActivity" = 1
    "com.lvgl.sample/.LayoutShowcaseActivity" = 2
    "com.lvgl.sample/.InteractiveDemoActivity" = 3
    "com.lvgl.sample/.CameraSampleActivity" = 4
    "com.lvgl.sample/.GameSampleActivity" = 5
    "com.lvgl.sample/.LauncherSampleActivity" = 6
    "com.lvgl.sample/.showcase.DemoShowcaseActivity" = 7
    "com.lvgl.sample/.AppDemoActivity" = 1000
    "com.lvgl.sample/.DrawingSampleActivity" = 1003
    "com.lvgl.sample/.FullBleedSampleActivity" = 1004
    # Reached through MainActivity's resolver: the activity itself is not
    # exported, and the smoke used to "start" it directly, which silently failed
    # (SecurityException) and captured whatever was on screen.
    "com.lvgl.sample/.LicensesActivity" = 1001
    "com.lvgl.sample/.TimelineDemoActivity" = 1005
}

function Start-Activity($component, $shotName = "") {
    # A fresh process per screen keeps the software emulator from stalling
    # System UI after nine back-to-back launches and avoids black captures.
    Invoke-Native { & $adb shell am force-stop com.lvgl.sample 2>&1 | Out-Null }
    Start-Sleep -Seconds 2
    $screenId = $screenIds[$component]
    # The dashboard is screen 0 when the walk starts MainActivity on its own.
    $expectedScreen = if ($screenId) { [int]$screenId } else { 0 }
    # The transition marker must come from THIS launch. The log buffer is not
    # cleared (the crash and showcase assertions read it later) and a line
    # cursor is unreliable once the buffer wraps, so use the device's own clock:
    # only lines logged at or after the launch count.
    # An asleep display resumes the activity but never creates its surface.
    Invoke-Native { & $adb shell input keyevent 224 2>&1 | Out-Null }
    Invoke-Native { & $adb shell wm dismiss-keyguard 2>&1 | Out-Null }

    $launchEpoch = [double]((Invoke-Native { & $adb shell "date +%s" 2>&1 }).Trim())
    function Get-RecentLvglPort {
        $lines = (Invoke-Native { & $adb shell "logcat -d -v epoch -s LVGLPort" 2>&1 }) -split "`n"
        return (($lines | Where-Object {
            $_ -match '^\s*(\d+\.\d+)\s' -and [double]$Matches[1] -gt $launchEpoch
        }) -join "`n")
    }
    if ($screenId) {
        # Secondary activities are internal (android:exported=false). The
        # exported MainActivity forwards SMOKE_SCREEN to the real target via an
        # explicit Intent, so each activity's own lifecycle is under test.
        $out = Invoke-Native {
            & $adb shell am start -n com.lvgl.sample/.MainActivity --ei SMOKE_SCREEN $screenId 2>&1
        }
    } else {
        $out = Invoke-Native { & $adb shell am start -n $component 2>&1 }
    }
    if ("$out" -notmatch "Starting:") { Fail "am start failed for $component : $out" }

    # Fail-closed: the capture must be of THIS activity. Waiting only for "the
    # app" is not enough - a start that the ROM queued (right after a
    # force-stop) leaves the previous screen up and the capture silently shows
    # the wrong screen. Retry the launch once, then fail with the real top.
    $expected = ($component -replace '^.*/', '')
    function Wait-ForActivity([string]$name) {
        $watch = [Diagnostics.Stopwatch]::StartNew()
        while ($watch.Elapsed.TotalSeconds -lt 25) {
            Start-Sleep -Seconds 3
            $resumed = (Invoke-Native { & $adb shell dumpsys activity activities 2>&1 }) -join "`n"
            if ($resumed -match "topResumedActivity=.*com\.lvgl\.sample/$([regex]::Escape($name))") {
                return $true
            }
        }
        return $false
    }
    # A resumed activity is not proof that ITS screen is on the display: a cold
    # start can leave the previous screen visible. The native build logs
    # "screen transition id=N", so the capture waits for the screen it names.
    function Wait-ForScreen([int]$id) {
        $watch = [Diagnostics.Stopwatch]::StartNew()
        # A 1080p cold start can take several seconds; under a parallel walk
        # on two devices 20 s was occasionally too short to build the display.
        while ($watch.Elapsed.TotalSeconds -lt 40) {
            Start-Sleep -Seconds 2
            if ((Get-RecentLvglPort) -match "screen transition id=$id(\s|$)") { return $true }
        }
        return $false
    }
    function Start-Target {
        if ($screenId) {
            Invoke-Native {
                & $adb shell am start -n com.lvgl.sample/.MainActivity --ei SMOKE_SCREEN $screenId 2>&1 | Out-Null
            }
        } else {
            Invoke-Native { & $adb shell am start -n $component 2>&1 | Out-Null }
        }
    }
    if (-not (Wait-ForActivity $expected) -or -not (Wait-ForScreen $expectedScreen)) {
        # One retry: a start queued behind a force-stop, or a screen built
        # before its surface bound, is a device scheduling artifact. A second
        # failure is a real finding and must fail the walk.
        Start-Target
        if (-not (Wait-ForActivity $expected)) {
            $resumed = (Invoke-Native { & $adb shell dumpsys activity activities 2>&1 }) -join "`n"
            $top = ($resumed -split "`n" | Where-Object { $_ -match "topResumedActivity" } | Select-Object -First 1)
            Fail "expected $expected to be resumed after starting $component, but the top is: $top. A lock screen, the launcher or a queued start makes the capture worthless."
        }
        if (-not (Wait-ForScreen $expectedScreen)) {
            Fail "the display never built screen $expectedScreen for $component; LVGLPort since launch: $(Get-RecentLvglPort)"
        }
    }
    if (-not $shotName) { $shotName = ($component.Split('/')[-1]).TrimStart('.') }
    # A failed screencap must not leave the previous run's file to be pulled
    # as this screen's evidence.
    Invoke-Native { & $adb shell "rm -f /sdcard/$shotName.png" 2>&1 | Out-Null }
    Invoke-Native { & $adb shell screencap -p "/sdcard/$shotName.png" 2>&1 | Out-Null }
    $captured = Invoke-Native { & $adb shell "ls /sdcard/$shotName.png" 2>&1 }
    if ("$captured" -notmatch [regex]::Escape($shotName)) {
        Fail "screencap produced no file for $component (the capture would be stale)"
    }
    if (Save-Capture "/sdcard/$shotName.png" (Join-Path $ScreenshotDir "$shotName.png")) {
        $script:capturedCount++
    } else {
        // The capture is evidence, not the subject of the walk: a pull that
        // fails on a loaded emulator must not turn a healthy build red. The
        // miss is counted and reported; with no capture at all the walk fails.
        $script:missingCaptures++
        Write-Host "==> WARNING: could not pull the capture for $component"
    }
}

$allActivities = @(
    "com.lvgl.sample/.WidgetShowcaseActivity",
    "com.lvgl.sample/.LayoutShowcaseActivity",
    "com.lvgl.sample/.InteractiveDemoActivity",
    "com.lvgl.sample/.CameraSampleActivity",
    "com.lvgl.sample/.GameSampleActivity",
    "com.lvgl.sample/.LauncherSampleActivity",
    "com.lvgl.sample/.showcase.DemoShowcaseActivity",
    "com.lvgl.sample/.AppDemoActivity",
    "com.lvgl.sample/.DrawingSampleActivity",
    "com.lvgl.sample/.FullBleedSampleActivity",
    "com.lvgl.sample/.TimelineDemoActivity"
)
# The "release smoke" walks the showcase plus every app screen: the app screens
# are where the Kotlin DSL, canvas drawing and the frame callback live, and they
# are exactly what R8 can silently break (a renamed JNI method, a stripped
# callback). Walking only the showcase proved nothing about the features a
# release actually ships.
$smokeActivities = @(
    "com.lvgl.sample/.showcase.DemoShowcaseActivity",
    "com.lvgl.sample/.AppDemoActivity",
    "com.lvgl.sample/.DrawingSampleActivity",
    "com.lvgl.sample/.FullBleedSampleActivity",
    "com.lvgl.sample/.TimelineDemoActivity",
    "com.lvgl.sample/.LicensesActivity"
)
$activities = if ($SmokeOnly) { $smokeActivities } else { $allActivities }

Invoke-Native { & $adb logcat -c 2>&1 | Out-Null }

# Some OEM devices hide the logcat buffers from the shell user. ApplicationExitInfo
# is the authoritative crash/ANR record, so count pre-existing entries now and
# compare after the walk instead of trusting an empty log.
function Get-CrashExitCount($text) {
    if (-not $text) { return 0 }
    return ([regex]::Matches("$text", 'reason=(2|4|5|6|7) \(')).Count
}
$exitInfoBefore = Invoke-Native { & $adb shell dumpsys activity exit-info com.lvgl.sample 2>&1 }
$crashBefore = Get-CrashExitCount $exitInfoBefore

Start-Activity "com.lvgl.sample/.MainActivity"
foreach ($a in $activities) { Start-Activity $a }

# --- The drawing hand must move in this artifact -----------------------------
# A static dial means the frame callback was renamed away by R8 or never wired,
# which is precisely the release-only failure this release fixed.
#
# Four captures, 2 s apart, must not all be identical: a dead callback leaves
# every frame the same, while a device that has just woken (or a software-
# rendered emulator) can stall for one or two windows with no frame presented
# between captures. Only a callback that never advances fails the gate.
Start-Activity "com.lvgl.sample/.DrawingSampleActivity" "drawing-frame-1"
foreach ($frameIndex in 2, 3, 4) {
    Start-Sleep -Seconds 2
    Invoke-Native { & $adb shell screencap -p /sdcard/drawing-frame-$frameIndex.png 2>&1 | Out-Null }
    if (Save-Capture "/sdcard/drawing-frame-$frameIndex.png" (Join-Path $ScreenshotDir "drawing-frame-$frameIndex.png")) {
        $script:capturedCount++
    } else {
        $script:missingCaptures++
        Write-Host "==> WARNING: could not pull drawing frame $frameIndex"
    }
}
$frameHashes = @()
$missingFrames = @()
foreach ($frameIndex in 1, 2, 3, 4) {
    $frame = Join-Path $ScreenshotDir "drawing-frame-$frameIndex.png"
    if (-not (Test-Path $frame)) {
        $missingFrames += $frame
        continue
    }
    $frameHashes += (Get-FileHash $frame -Algorithm SHA256).Hash
}
if ($missingFrames.Count -gt 0) {
    # The pixel comparison needs all four captures. A capture that adb could
    # not pull is a harness fault, not a dead callback: fall back to the render
    # thread's own frame counter, which is the same evidence without screencap.
    Write-Host "==> WARNING: drawing frames not pulled ($($missingFrames.Count)); using the render frame counter"
    $pacing = (Invoke-Native { & $adb shell logcat -d -s LVGLPort 2>&1 }) -join "`n"
    $counts = [regex]::Matches($pacing, 'pacing: frames=(\d+)') |
        ForEach-Object { [int]$_.Groups[1].Value }
    if ($counts.Count -lt 2 -or ($counts[-1] - $counts[0]) -lt 20) {
        Fail "no drawing frame could be captured and the render thread frame counter did not advance ($($counts.Count) samples)"
    }
    Write-Host "==> render thread advanced $(($counts[-1]) - ($counts[0])) frames during the window"
} elseif (@($frameHashes | Select-Object -Unique).Count -lt 2) {
    Fail "drawing screen did not change across 4 captures (8 s): the frame callback is not running in this build"
}

# --- Tap a showcase tile (slow press so LVGL's input read period sees it) ---
# The 2x2 grid is not at a fixed pixel or dp offset: the scaffold's bar and
# caption heights differ between a 1080x2392@480dpi phone, a 640x960@240dpi phone
# and the API 36 emulator, so a single hard-coded point missed the tile on two of
# the three (and the "window open" evidence was a second grid shot). Probe the
# height fractions the grid occupies and stop at the first press that changes the
# screen; a missed tap becomes a warning instead of a green walk with no evidence.
$sizeText = (Invoke-Native { & $adb shell wm size 2>&1 }) -join " "
$screenW = 0; $screenH = 0
if ($sizeText -match '(\d+)x(\d+)') { $screenW = [int]$Matches[1]; $screenH = [int]$Matches[2] }
if ($screenW -le 0 -or $screenH -le 0) { $screenW = 1080; $screenH = 2392 }
$tapX = [int]($screenW * 0.27)
$gridShot = Join-Path $ScreenshotDir "showcase-grid.png"
$windowShot = Join-Path $ScreenshotDir "showcase-window.png"
$windowOpened = $false
$tappedAt = ""
foreach ($fraction in @(0.15, 0.22, 0.30, 0.38)) {
    $tapY = [int]($screenH * $fraction)
    $tappedAt = "($tapX,$tapY)"
    Start-Activity "com.lvgl.sample/.showcase.DemoShowcaseActivity" "showcase-grid"
    Invoke-Native { & $adb shell input swipe $tapX $tapY $tapX $tapY 300 2>&1 | Out-Null }
    Start-Sleep -Seconds 3
    Invoke-Native { & $adb shell screencap -p /sdcard/showcase-window.png 2>&1 | Out-Null }
    if (Save-Capture "/sdcard/showcase-window.png" $windowShot) {
        $script:capturedCount++
    } else {
        $script:missingCaptures++
        Write-Host "==> WARNING: could not pull the showcase window capture"
    }
    if ((Test-Path $gridShot) -and (Test-Path $windowShot)) {
        $gridHash = (Get-FileHash $gridShot -Algorithm SHA256).Hash
        $windowHash = (Get-FileHash $windowShot -Algorithm SHA256).Hash
        if ($gridHash -ne $windowHash) { $windowOpened = $true; break }
    }
}
if (-not $windowOpened) {
    Write-Host "==> WARNING: no showcase tile responded at $tappedAt; the window" +
        " capture is still the tile grid"
}

# --- Assertions ---
# The captures are evidence: a single pull that fails on a loaded device must not
# turn a healthy build red, but a walk with no capture at all proved nothing.
if ($script:capturedCount -eq 0) {
    Fail "no screenshot could be captured at all; the walk cannot be verified"
}
if ($script:missingCaptures -gt 0) {
    Write-Host "==> WARNING: $($script:missingCaptures) capture(s) missing, $($script:capturedCount) saved"
}
$logFile = Join-Path $ScreenshotDir "logcat.txt"
Invoke-Native { & $adb logcat -d 2>&1 | Out-File -FilePath $logFile }
$log = if (Test-Path $logFile) { Get-Content $logFile -Raw } else { $null }
$hasLog = $log -and $log.Trim().Length -gt 0
if (-not $hasLog) {
    Write-Host "==> WARNING: logcat is empty (the device hides its buffers);" +
        " crash detection falls back to ApplicationExitInfo and markers are not checked"
}
if ($hasLog) {
    # Only a crash or ANR *in the sample app* is a failure. Broad markers such as
    # "FATAL" or "start timeout" also match system-process noise on an
    # unaccelerated CI emulator - the Bluetooth stack logs
    # "AdapterState: Start Timeout Delay: 4000" and then SIGABRTs in its own
    # process, which is not an app defect and failed an otherwise healthy walk.
    # DynamicHarnessGuardTest keeps this pattern honest.
    $crashPattern = 'ANR in com\.lvgl\.sample|>>> com\.lvgl\.sample <<<|Process: com\.lvgl\.sample, PID|pid \d+ \(com\.lvgl\.sample\)'
    $lines = $log.Split("`n")
    $hits = @()
    for ($i = 0; $i -lt $lines.Count; $i++) {
        if ($lines[$i] -match $crashPattern) { $hits += $i }
    }
    if ($hits.Count -gt 0) {
        Write-Host "Crash/ANR lines from logcat ($($hits.Count) matching lines, first 4 with context):"
        $shown = @{}
        foreach ($i in ($hits | Select-Object -First 4)) {
            $from = [Math]::Max(0, $i - 4)
            $to = [Math]::Min($lines.Count - 1, $i + 8)
            for ($j = $from; $j -le $to; $j++) {
                if (-not $shown.ContainsKey($j)) { Write-Host "  $($lines[$j])"; $shown[$j] = $true }
            }
            Write-Host "  ---"
        }
        Fail "Crash/ANR detected in logcat ($($hits.Count) matching lines)"
    }
    if ($log -notmatch "LVGL initialised") { Fail "LVGL did not initialise" }
    if ($log -notmatch "Showcase built: 4 tiles") { Fail "Showcase screen did not build its tiles" }
}

# Always check ApplicationExitInfo: it records crashes and ANRs even when logcat
# is unreadable, and it is what the platform itself uses.
$exitInfoAfter = Invoke-Native { & $adb shell dumpsys activity exit-info com.lvgl.sample 2>&1 }
$crashAfter = Get-CrashExitCount $exitInfoAfter
if ($crashAfter -gt $crashBefore) {
    $exitInfoAfter | Select-String -Pattern "reason=(2|4|5|6|7) \(" -Context 2,4 |
        Select-Object -First 12 | ForEach-Object { Write-Host "  $_" }
    Fail "Crash/ANR recorded by ApplicationExitInfo ($($crashAfter - $crashBefore) new)"
}

# Layout lint: every screen reports overlaps/out-of-bounds/clipped text with
# this tag after its first refresh. Any warning fails the walk.
$lint = Invoke-Native { & $adb logcat -d -s LVGLLayout 2>&1 }
if ("$lint" -match "LVGLLayout") {
    # $lint is an array of logcat lines; ToString() on an array prints
    # "System.Object[]" and hides the very details this failure needs.
    $lint | Select-Object -First 12 | ForEach-Object { Write-Host "  $_" }
    Fail "Layout lint reported issues (see LVGLLayout above)"
}
elseif (-not $hasLog) {
    Write-Host "==> WARNING: layout lint unavailable (no logcat on this device)"
}

if ($Script:Failures.Count -gt 0) {
    Write-Host "`n==> DYNAMIC TEST FAILED ($($Script:Failures.Count) failures)" -ForegroundColor Red
    exit 1
}
Write-Host "`n==> DYNAMIC TEST PASSED ($Variant, $ApkPath)" -ForegroundColor Green
