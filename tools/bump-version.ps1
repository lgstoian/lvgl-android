#!/usr/bin/env pwsh
<#
.SYNOPSIS
    Bumps the release version everywhere it appears.

.DESCRIPTION
    `gradle.properties` is the single source of truth, but the version is also
    copied into the scaffolding plugin, the template project and the "applies
    to" banner of the docs. This script rewrites every copy in one pass so a
    release cannot leave a stale coordinate or a stale doc banner behind (the
    template copy used to be updated by hand and `tools/verify.ps1` caught it
    only after the version had already moved).

    Copies updated:
      - gradle.properties                     lvgl.versionName / versionCode
      - build-logic/.../LvglAppGenerator.kt   FRAMEWORK_VERSION
      - template/app/build.gradle.kts         dependency coordinate
      - template/README.md                    the same coordinate in prose
      - docs/*.md, SECURITY.md, SUPPORT.md    "Applies to vX.Y.Z",
                                              "requirements for vX.Y.Z",
                                              the public-API banner and the
                                              versionCode statement

    `LvglAppGeneratorTest.frameworkVersionMatchesEveryCopy` asserts the
    generator constant and both template files agree with gradle.properties;
    run tools/verify.ps1 afterwards.

.PARAMETER Version
    The new semantic version, e.g. 1.4.2.

.PARAMETER VersionCode
    The new version code. Defaults to the current code + 1.
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$Version,
    [int]$VersionCode = 0
)

$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path $PSScriptRoot -Parent
$Props = Join-Path $RepoRoot "gradle.properties"

if (-not (Test-Path $Props)) { throw "gradle.properties not found: $Props" }
if ($Version -notmatch '^\d+\.\d+\.\d+$') {
    throw "Version must be semantic (x.y.z), got '$Version'"
}

# --- Read the current values before touching anything -----------------------
$propsText = Get-Content $Props -Raw
$oldName = ([regex]'lvgl\.versionName=(\S+)').Match($propsText).Groups[1].Value
$oldCode = [int](([regex]'lvgl\.versionCode=(\d+)').Match($propsText).Groups[1].Value)
if (-not $oldName) { throw "lvgl.versionName not found in $Props" }

$newCode = if ($VersionCode -gt 0) { $VersionCode } else { $oldCode + 1 }
if ($newCode -le $oldCode) {
    throw "versionCode must increase (current $oldCode, requested $newCode)"
}

$propsText = [regex]::Replace($propsText, '(?m)^lvgl\.versionName=.*$', "lvgl.versionName=$Version")
$propsText = [regex]::Replace($propsText, '(?m)^lvgl\.versionCode=.*$', "lvgl.versionCode=$newCode")
Set-Content -NoNewline -Path $Props -Value $propsText
Write-Host ("gradle.properties: {0} (code {1}) -> {2} (code {3})" -f $oldName, $oldCode, $Version, $newCode)

# --- Rewrite every copy -----------------------------------------------------
$coordinateOld = [regex]::Escape("com.lvgl.android:lvgl-android:$oldName")
$coordinateNew = "com.lvgl.android:lvgl-android:$Version"
$bannerOld = [regex]::Escape("> Applies to v$oldName.")
$bannerNew = "> Applies to v$Version."
$proseOld = [regex]::Escape("requirements for v$oldName.")
$proseNew = "requirements for v$Version."
$apiOld = [regex]::Escape("**v$oldName**. It documents")
$apiNew = "**v$Version**. It documents"

$targets = @(
    @{
        Path = "build-logic/src/main/kotlin/com/lvgl/android/build/LvglAppGenerator.kt"
        Patterns = @(
            @{ Pattern = 'FRAMEWORK_VERSION = "\d+\.\d+\.\d+"'; Replacement = "FRAMEWORK_VERSION = `"$Version`"" }
        )
    },
    @{
        Path = "template/app/build.gradle.kts"
        Patterns = @(
            @{ Pattern = $coordinateOld; Replacement = $coordinateNew }
        )
    },
    @{
        Path = "template/README.md"
        Patterns = @(
            @{ Pattern = $coordinateOld; Replacement = $coordinateNew }
        )
    },
    @{
        Path = "SECURITY.md"
        Patterns = @(
            @{ Pattern = $bannerOld; Replacement = $bannerNew },
            @{ Pattern = "v\d+\.\d+\.\d+ is versionCode \d+\."; Replacement = "v$Version is versionCode $newCode." }
        )
    },
    @{
        Path = "SUPPORT.md"
        Patterns = @(
            @{ Pattern = $bannerOld; Replacement = $bannerNew }
        )
    },
    @{
        Path = "docs/accessibility.md"
        Patterns = @(@{ Pattern = $bannerOld; Replacement = $bannerNew })
    },
    @{
        Path = "docs/interop.md"
        Patterns = @(@{ Pattern = $bannerOld; Replacement = $bannerNew })
    },
    @{
        Path = "docs/migration.md"
        Patterns = @(@{ Pattern = $bannerOld; Replacement = $bannerNew })
    },
    @{
        Path = "docs/performance.md"
        Patterns = @(@{ Pattern = $bannerOld; Replacement = $bannerNew })
    },
    @{
        Path = "docs/play-store.md"
        Patterns = @(@{ Pattern = $proseOld; Replacement = $proseNew })
    },
    @{
        Path = "docs/public-api.md"
        Patterns = @(@{ Pattern = $apiOld; Replacement = $apiNew })
    }
)

$updated = 0
foreach ($target in $targets) {
    $path = Join-Path $RepoRoot $target.Path
    if (-not (Test-Path $path)) {
        throw "Expected file for a version copy is missing: $($target.Path)"
    }
    $text = Get-Content $path -Raw
    $new = $text
    foreach ($replacement in $target.Patterns) {
        $new = [regex]::Replace($new, $replacement.Pattern, $replacement.Replacement)
    }
    if ($new -ne $text) {
        Set-Content -NoNewline -Path $path -Value $new
        Write-Host ("updated {0}" -f $target.Path)
        $updated++
    } else {
        Write-Host ("unchanged {0}" -f $target.Path) -ForegroundColor DarkGray
    }
}

Write-Host ""
Write-Host ("Version bumped to {0} (versionCode {1}); {2} file(s) updated." -f $Version, $newCode, ($updated + 1)) -ForegroundColor Green
Write-Host "Next: tools\verify.ps1, then the release checklist." -ForegroundColor DarkGray
