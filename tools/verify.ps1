#!/usr/bin/env pwsh
<#
.SYNOPSIS
    One command for the whole release gate set.

.DESCRIPTION
    Runs, in order and fail-closed:

      1. build-logic tests            (generator + version consistency)
      2. unit + guard tests           (library debug/release, sample, apiCheck)
      3. native tests                 (host build of the production UI kit)
      4. native tests under ASan      (the class of bug CI used to find first)
      5. debug APKs, both ABIs
      6. release APKs + AAB           (separate invocations; see AGENTS.md)
      7. template release              (Play-ready template, R8 survives JNI)
      8. size report                  (budget: 4/4/6 MB)
      9. lint (debug + release vital)
     10. release smoke on a device    (release APK, trimmed walk)

    Every gate writes build/verify/<n>-<name>.log and the script prints a table
    with pass/fail and duration, then exits non-zero if any required gate failed.

    Switches exist for fast local loops, but the release checklist requires a run
    with none of them.

.PARAMETER SkipSmoke
    Skip the device smoke (no device needed).

.PARAMETER SkipRelease
    Skip assembleRelease / bundle / size / lint (no signed release build).

.PARAMETER SkipLint
    Skip lintDebug.

.PARAMETER SkipAsan
    Skip the ASan native run.

.PARAMETER RequireAsan
    Fail when no ASan-capable compiler is available instead of reporting SKIPPED.

.PARAMETER KeepGoing
    Run every gate even after one fails (useful to see the whole damage at once).

.PARAMETER Device
    adb serial for the smoke (defaults to the only connected device).

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File tools\verify.ps1
    powershell -ExecutionPolicy Bypass -File tools\verify.ps1 -SkipRelease -SkipSmoke -SkipAsan
#>
[CmdletBinding()]
param(
    [switch]$SkipSmoke,
    [switch]$SkipRelease,
    [switch]$SkipLint,
    [switch]$SkipAsan,
    [switch]$RequireAsan,
    [switch]$KeepGoing,
    [string]$Device,
    [string]$JavaHome,
    [string]$AndroidHome
)

$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path $PSScriptRoot -Parent
$LogDir = Join-Path $RepoRoot "build/verify"
New-Item -ItemType Directory -Force -Path $LogDir | Out-Null

$script:results = New-Object System.Collections.Generic.List[object]

# Resolve the documented toolchain (AGENTS.md). A JAVA_HOME pointing at a newer
# JDK is rejected: the build documents JDK 17, and a mismatch fails deep inside
# Gradle with a much less useful message.
function Get-JavaMajor {
    param([string]$JavaDir)
    $java = Join-Path $JavaDir "bin\java.exe"
    if (-not (Test-Path $java)) { return 0 }
    # `java -version` writes to stderr, which would abort under
    # $ErrorActionPreference = 'Stop'; probe it with the preference relaxed.
    $previous = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try { $line = & $java -version 2>&1 | Select-Object -First 1 } finally { $ErrorActionPreference = $previous }
    if ("$line" -match 'version "(\d+)') { return [int]$Matches[1] }
    return 0
}

function Resolve-Toolchain {
    $candidates = @()
    if ($JavaHome) { $candidates += $JavaHome }
    if ($env:JAVA_HOME) { $candidates += $env:JAVA_HOME }
    $java = $null
    foreach ($candidate in $candidates) {
        if ((Get-JavaMajor $candidate) -eq 17) { $java = $candidate; break }
    }
    if (-not $java) {
        $seen = ($candidates | ForEach-Object { "$(Get-JavaMajor $_) at $_" }) -join ", "
        throw "No JDK 17 found (looked at: $seen). Set -JavaHome or JAVA_HOME to JDK 17 (see AGENTS.md)."
    }
    $android = if ($AndroidHome) { $AndroidHome } elseif ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { "" }
    if (-not $android) {
        throw "ANDROID_HOME is not set. Set -AndroidHome or ANDROID_HOME to the SDK root (see AGENTS.md)."
    }
    if (-not (Test-Path (Join-Path $android "platform-tools\adb.exe"))) {
        throw "Android SDK not found at '$android'. Set -AndroidHome or ANDROID_HOME (see AGENTS.md)."
    }
    $env:JAVA_HOME = $java
    $env:ANDROID_HOME = $android
    $env:ANDROID_SDK_ROOT = $android
    return @{ Java = $java; Android = $android; Adb = (Join-Path $android "platform-tools\adb.exe") }
}

# One gate: streams output live, tees it to a log, records pass/fail and timing.
function Invoke-Gate {
    param(
        [Parameter(Mandatory)][string]$Name,
        [string]$FileName,
        [Parameter(Mandatory)][scriptblock]$Action
    )
    $index = $script:results.Count + 1
    if (-not $FileName) { $FileName = "{0:d2}-{1}.log" -f $index, ($Name -replace '[^A-Za-z0-9]+', '-').Trim('-').ToLowerInvariant() }
    $log = Join-Path $LogDir $FileName
    $sw = [Diagnostics.Stopwatch]::StartNew()
    Write-Host ""
    Write-Host ("=== [{0}] {1} ===" -f $index, $Name) -ForegroundColor Cyan
    Write-Host ("    log: {0}" -f $log) -ForegroundColor DarkGray
    $code = 0
    # Native tools (gradlew, java, the test binary) write progress to stderr;
    # under 'Stop' a stderr line would be thrown as an error, not reported as
    # output, so the gate never sees the real exit code.
    $previousPreference = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        $code = & $Action $log
    } catch {
        Write-Host ("    EXCEPTION: {0}" -f $_.Exception.Message) -ForegroundColor Red
        $code = 1
    } finally {
        $ErrorActionPreference = $previousPreference
    }
    $sw.Stop()
    if ($null -eq $code) { $code = 0 }
    $ok = ($code -eq 0)
    $script:results.Add([pscustomobject]@{
        Gate = $Name
        Result = if ($ok) { "PASS" } else { "FAIL" }
        Seconds = [math]::Round($sw.Elapsed.TotalSeconds, 1)
        ExitCode = $code
        Log = $log
    })
    if ($ok) {
        Write-Host ("    PASS ({0:N1}s)" -f $sw.Elapsed.TotalSeconds) -ForegroundColor Green
    } else {
        Write-Host ("    FAIL ({0:N1}s, exit {1}); tail of {2}:" -f $sw.Elapsed.TotalSeconds, $code, (Split-Path $log -Leaf)) -ForegroundColor Red
        Get-Content $log -Tail 12 -ErrorAction SilentlyContinue | ForEach-Object { Write-Host "      $_" }
        if (-not $KeepGoing) { throw "Gate failed: $Name" }
    }
}

function Invoke-NativeLogged {
    param([scriptblock]$Command, [string]$Log)
    # Out-Host keeps the output out of the function's return value: a gate
    # reads its exit code, not the build log as an object array.
    & $Command 2>&1 | Tee-Object -FilePath $Log | Out-Host
    return $LASTEXITCODE
}

function Invoke-GradleLogged {
    param([string]$Tasks, [string]$Log, [string]$Extra = "")
    $gradlew = if ($IsWindows -or ($env:OS -eq "Windows_NT")) { ".\gradlew.bat" } else { "./gradlew" }
    # Argument array, not Invoke-Expression: a task path such as
    # ':build-logic:test' is not a valid PowerShell expression.
    $arguments = @()
    if ($Tasks) { $arguments += (-split $Tasks) }
    if ($Extra) { $arguments += (-split $Extra) }
    $arguments += "--no-daemon"
    Write-Host ("    $ " + $gradlew + " " + ($arguments -join " ")) -ForegroundColor DarkGray
    & $gradlew @arguments 2>&1 | Tee-Object -FilePath $Log | Out-Host
    return $LASTEXITCODE
}

# --- Preconditions -----------------------------------------------------------
Write-Host "verify: release gate set" -ForegroundColor White
$tools = Resolve-Toolchain
Write-Host ("    JAVA_HOME    = {0}" -f $tools.Java)
Write-Host ("    ANDROID_HOME = {0}" -f $tools.Android)
Push-Location $RepoRoot
try {
    # 1. build-logic: generator output, scaffolding plugin, version consistency.
    Invoke-Gate "build-logic (generator + version)" -Action {
        Invoke-GradleLogged -Tasks ":build-logic:test" -Log $args[0]
    }

    # 2. Unit, guard and API compatibility tests.
    Invoke-Gate "unit + guard + apiCheck" -Action {
        Invoke-GradleLogged -Log $args[0] -Tasks ":lvgl-android:testDebugUnitTest :lvgl-android:testReleaseUnitTest :app:testDebugUnitTest :lvgl-android:apiCheck"
    }

    # 3. Native host tests (production UI kit, debug build).
    Invoke-Gate "native tests" -Action {
        $log = $args[0]
        $config = Invoke-NativeLogged -Log $log -Command { cmake -S native-tests -B native-tests/build -G Ninja -DCMAKE_BUILD_TYPE=Debug }
        if ($config -ne 0) { return $config }
        $build = Invoke-NativeLogged -Log $log -Command { cmake --build native-tests/build -j }
        if ($build -ne 0) { return $build }
        return Invoke-NativeLogged -Log $log -Command { & "native-tests/build/native_tests.exe" }
    }

    # 4. Native tests under AddressSanitizer. This is the class of bug a device
    #    cannot report (a stack-use-after-scope read) and it used to surface in
    #    CI before it surfaced anywhere else. On Windows the reliable path is
    #    WSL: a mingw gcc usually ships without libasan. A host compiler is used
    #    only when its ASan runtime actually exists, which is probed instead of
    #    discovered by a link error.
    function Test-AsanRuntime {
        param([string]$Compiler)
        if (-not $Compiler) { return $false }
        $lib = & $Compiler -print-file-name=libasan.so 2>$null
        if ($LASTEXITCODE -ne 0 -or -not $lib) { return $false }
        return (Test-Path $lib.Trim())
    }

    function ConvertTo-WslPath {
        param([string]$WindowsPath)
        $full = (Resolve-Path $WindowsPath).Path
        if ($full -match '^([A-Za-z]):(.*)$') {
            $drive = $Matches[1].ToLowerInvariant()
            $rest = $Matches[2] -replace '\\', '/'
            return "/mnt/$drive$rest"
        }
        return ($full -replace '\\', '/')
    }

    if ($SkipAsan) {
        Write-Host ""
        Write-Host "=== [4] native tests under ASan ===" -ForegroundColor Cyan
        Write-Host "    SKIPPED (-SkipAsan)" -ForegroundColor Yellow
        $script:results.Add([pscustomobject]@{ Gate = "native tests under ASan"; Result = "SKIP"; Seconds = 0; ExitCode = 0; Log = "" })
    } else {
        $wslDistro = $null
        if (Get-Command wsl -ErrorAction SilentlyContinue) {
            # wsl.exe prints UTF-16; PowerShell 5.1 decodes it as ANSI with NULs
            # between characters, which makes `-d` fail with WSL_E_DISTRO_NOT_FOUND.
            # Strip everything that is not printable ASCII.
            $distros = @(wsl -l -q 2>$null |
                ForEach-Object { ($_ -replace '[^\x20-\x7E]', '').Trim() } |
                Where-Object { $_ })
            if ($distros.Count -gt 0) { $wslDistro = $distros[0] }
            if ($wslDistro) {
                Write-Host ("    wsl distro: {0}" -f $wslDistro) -ForegroundColor DarkGray
            }
        }
        if ($wslDistro) {
            $wslCwd = ConvertTo-WslPath $RepoRoot
            Write-Host ("    WSL: {0}  {1}" -f $wslDistro, $wslCwd) -ForegroundColor DarkGray
            Invoke-Gate "native tests under ASan" -FileName "04-native-asan.log" -Action {
                $log = $args[0]
                & wsl -d $wslDistro -e bash -lc "cd '$wslCwd' && sh tools/native-asan.sh" 2>&1 | Tee-Object -FilePath $log | Out-Host
                return $LASTEXITCODE
            }
        } else {
            $hostAsan = $null
            foreach ($candidate in @("gcc", "clang")) {
                $found = Get-Command $candidate -ErrorAction SilentlyContinue
                if ($found -and (Test-AsanRuntime $found.Source)) { $hostAsan = $found.Source; break }
            }
            if (-not $hostAsan) {
                $result = if ($RequireAsan) { "FAIL" } else { "SKIP" }
                Write-Host ""
                Write-Host "=== [4] native tests under ASan ===" -ForegroundColor Cyan
                Write-Host ("    {0}: no gcc/clang with libasan, and no WSL distro. " -f $result) -ForegroundColor $(if ($RequireAsan) { "Red" } else { "Yellow" })
                Write-Host "    Run 'sh tools/native-asan.sh' in WSL or Linux." -ForegroundColor DarkGray
                $script:results.Add([pscustomobject]@{ Gate = "native tests under ASan"; Result = $result; Seconds = 0; ExitCode = 0; Log = "" })
                if ($RequireAsan) { if (-not $KeepGoing) { throw "ASan required but unavailable" } }
            } else {
                $asanDir = "native-tests/build-asan"
                $cxx = Join-Path (Split-Path $hostAsan -Parent) "c++.exe"
                if (-not (Test-Path $cxx)) { $cxx = $hostAsan }
                Write-Host ("    compiler: {0}" -f $hostAsan) -ForegroundColor DarkGray
                Invoke-Gate "native tests under ASan" -FileName "04-native-asan.log" -Action {
                    $log = $args[0]
                    $env:CC = $hostAsan
                    $env:CXX = $cxx
                    $config = Invoke-NativeLogged -Log $log -Command { cmake -S native-tests -B $asanDir -G Ninja -DCMAKE_BUILD_TYPE=Debug -DNATIVE_TESTS_ASAN=ON }
                    if ($config -ne 0) { return $config }
                    $build = Invoke-NativeLogged -Log $log -Command { cmake --build $asanDir -j }
                    if ($build -ne 0) { return $build }
                    return Invoke-NativeLogged -Log $log -Command { & "$asanDir/native_tests.exe" }
                }
            }
        }
    }

    # 5. Debug APKs, both ABIs (the layout-lint walk in CI uses one of them).
    Invoke-Gate "assembleDebug (arm64 + x86_64)" -Action {
        Invoke-GradleLogged -Tasks ":app:assembleDebug" -Log $args[0]
    }

    if (-not $SkipRelease) {
        # 6. Release APKs and the Play bundle. Two invocations on purpose.
        Invoke-Gate "assembleRelease" -Action {
            Invoke-GradleLogged -Tasks "assembleRelease" -Log $args[0]
        }
        Invoke-Gate "bundleRelease (no splits)" -Action {
            Invoke-GradleLogged -Tasks "bundleRelease" -Extra "-Plvgl.bundleNoSplits=true" -Log $args[0]
        }

        # 7. The shipped template as a release build. It exercises the same
        #    Play contract a new app inherits (R8 + resource shrinking over the
        #    library's JNI bridge, its own signing/proguard setup) instead of
        #    only unit-checking its files. [BC-043]
        Invoke-Gate "template release (Play-ready)" -Action {
            $log = $args[0]
            & ".\gradlew.bat" -p "template" ":app:assembleRelease" "--no-daemon" 2>&1 | Tee-Object -FilePath $log | Out-Host
            return $LASTEXITCODE
        }
        Invoke-Gate "size report" -Action {
            Invoke-NativeLogged -Log $args[0] -Command { & "powershell" -ExecutionPolicy Bypass -File "tools/size-report.ps1" }
        }

        # 8. Lint: debug findings first, then the release-vital gate.
        if (-not $SkipLint) {
            Invoke-Gate "lint (debug)" -Action {
                Invoke-GradleLogged -Tasks ":app:lintDebug" -Log $args[0]
            }
        }
        Invoke-Gate "lintVitalRelease" -Action {
            Invoke-GradleLogged -Tasks ":app:lintVitalRelease" -Log $args[0]
        }
    }

    # 9. Release smoke on a real device/emulator.
    if ($SkipSmoke) {
        Write-Host ""
        Write-Host "=== device smoke ===" -ForegroundColor Cyan
        Write-Host "    SKIPPED (-SkipSmoke)" -ForegroundColor Yellow
        $script:results.Add([pscustomobject]@{ Gate = "release smoke"; Result = "SKIP"; Seconds = 0; ExitCode = 0; Log = "" })
    } else {
        $serial = $Device
        if (-not $serial) {
            $serial = & $tools.Adb devices | Select-String -Pattern "\bdevice$" | Select-Object -First 1
            if ($serial) { $serial = ($serial -split "\s+")[0] }
        }
        if (-not $serial) {
            Write-Host ""
            Write-Host "=== device smoke ===" -ForegroundColor Cyan
            Write-Host "    FAIL: no connected device; pass -Device <serial> or -SkipSmoke" -ForegroundColor Red
            $script:results.Add([pscustomobject]@{ Gate = "release smoke"; Result = "FAIL"; Seconds = 0; ExitCode = 1; Log = "" })
            if (-not $KeepGoing) { throw "no device for the release smoke" }
        } else {
            $env:ANDROID_SERIAL = $serial
            Write-Host ("    device: {0}" -f $serial) -ForegroundColor DarkGray
            Invoke-Gate "release smoke" -Action {
                Invoke-NativeLogged -Log $args[0] -Command {
                    & "powershell" -ExecutionPolicy Bypass -File "tools/dynamic-test.ps1" `
                        -ApkPath "app/build/outputs/apk/release/app-universal-release.apk" `
                        -Variant release -SmokeOnly
                }
            }
        }
    }
} finally {
    Pop-Location
}

# --- Summary -----------------------------------------------------------------
$width = 46
Write-Host ""
Write-Host ("{0}" -f ("=" * $width)) -ForegroundColor White
Write-Host "  verify summary"
Write-Host ("{0}" -f ("=" * $width)) -ForegroundColor White
foreach ($r in $script:results) {
    $color = switch ($r.Result) { "PASS" { "Green" } "FAIL" { "Red" } default { "Yellow" } }
    Write-Host ("  {0,-10} {1,-36} {2,7:N1}s" -f $r.Result, $r.Gate, $r.Seconds) -ForegroundColor $color
}
$total = ($script:results | Measure-Object -Property Seconds -Sum).Sum
Write-Host ("{0}" -f ("-" * $width)) -ForegroundColor White
Write-Host ("  total {0:N1}s" -f $total)
$failed = @($script:results | Where-Object { $_.Result -eq "FAIL" })
if ($failed.Count -gt 0) {
    Write-Host ""
    Write-Host ("RELEASE GATES FAILED ({0}):" -f $failed.Count) -ForegroundColor Red
    foreach ($r in $failed) { Write-Host ("  - {0} (log: {1})" -f $r.Gate, $r.Log) -ForegroundColor Red }
    exit 1
}
$skipped = @($script:results | Where-Object { $_.Result -eq "SKIP" })
if ($skipped.Count -gt 0) {
    Write-Host ""
    Write-Host ("PASSED with {0} skipped gate(s): {1}" -f $skipped.Count, (($skipped | ForEach-Object { $_.Gate }) -join ", ")) -ForegroundColor Yellow
    Write-Host "A release run must pass every gate (no -Skip* switches)." -ForegroundColor Yellow
} else {
    Write-Host ""
    Write-Host "RELEASE GATES PASSED" -ForegroundColor Green
}
exit 0
