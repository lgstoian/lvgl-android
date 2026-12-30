# Release checklist

Use this before tagging `v1.4.2` (2026-12-30). Every project-side item is
verifiable with a command; Play Console work is a manual user step (see below).

`tools/verify.ps1` runs the whole project-side gate set and prints a pass/fail
table; the individual commands below are the same gates spelled out, for when
one of them fails and you need the detail.

```powershell
powershell -ExecutionPolicy Bypass -File tools\verify.ps1
```

It must run with **no `-Skip*` switches** for a release. Each gate logs to
`build/verify/NN-<name>.log`.

## Version

- [ ] `gradle.properties`: `lvgl.versionCode=10` and `lvgl.versionName=1.4.2`
      (single source of truth; both modules read it).
      ```powershell
      pwsh tools/bump-version.ps1 -Version 1.4.2 -VersionCode 10   # macOS/Linux
      powershell -File tools\bump-version.ps1 -Version 1.4.2 -VersionCode 10   # Windows
      ```
      The script rewrites every copy in one pass: the generator constant, both
      template files, and the "applies to" banners. It refuses to lower
      `versionCode`.
- [ ] `LvglAppGeneratorTest.frameworkVersionMatchesEveryCopy` passes (run by
      `verify.ps1` gate 1): a stale template coordinate no longer reaches CI.
- [ ] `docs/size.md` is regenerated from the release build:
      `powershell -File tools\size-report.ps1 -Format markdown`.
- [ ] `CHANGELOG.md`: the `[1.4.2] - <date>` section is filled in and dated.

## API

- [ ] `:lvgl-android:apiCheck` passes and `lvgl-android/api/lvgl-android.api` is
      committed. On a deliberate API change, run `:lvgl-android:apiDump` first.
- [ ] Public KDoc is complete and `docs/public-api.md` matches the code.

## Build

- [ ] `.\gradlew.bat assembleRelease --no-daemon` succeeds and produces the
      per-ABI and universal release APKs.
- [ ] `.\gradlew.bat bundleRelease "-Plvgl.bundleNoSplits=true" --no-daemon`
      succeeds. This is a separate step: `bundleRelease` fails when ABI splits
      and R8 resource shrinking are both enabled, so splits are disabled for the
      AAB. A green `assembleRelease` does not prove the bundle works.
- [ ] `.\gradlew.bat lintVitalRelease --no-daemon` passes; `:app:lintDebug` was
      run and its findings are either fixed or explicitly accepted.
- [ ] `powershell -File tools\size-report.ps1 -Format markdown` reports every
      artifact under budget (4 MB per ABI, 6 MB universal/AAB) and fails if an
      expected ABI APK is missing.
- [ ] The AAB (the artifact Play receives) and all per-ABI APKs are produced.

## Tests

- [ ] Unit, guard and plugin tests pass (gate 1-2): `:build-logic:test`,
      `:lvgl-android:testDebugUnitTest`, `:lvgl-android:testReleaseUnitTest`,
      `:app:testDebugUnitTest`, `:lvgl-android:apiCheck`.
- [ ] **Native tests run under AddressSanitizer** (gate 4). On Windows this goes
      through WSL: `sh tools/native-asan.sh` inside the distro, or let
      `verify.ps1` find it. A stack-use-after-scope in the UI kit was first found
      only by CI before this gate existed locally.
- [ ] Integration wiring guards pass: `IntegrationGuardTest`, `V130GuardTest` and
      the `GuardCanaryTest` canaries for every wiring detector.
      [BC-037]
- [ ] Hybrid sample builds and is reachable: `HybridSampleActivity` is
      `exported="false"` and mixes `LvglSurfaceView` with native views.
- [ ] Camera preview aspect comes from `displayAspect` /
      `setDisplayAspectListener` (active array + `CaptureResult` crop), and
      tap-to-cycle enumerates logical and physical camera ids.
- [ ] Accessibility node provider is exercised on a device/emulator for an
      `LvglUi` app screen (id >= 1000); scope and fallback match
      `docs/accessibility.md`.
- [ ] Layout matrix (gate 3) passes: the dashboard, App Demo, drawing and
      full-bleed screens build clean at 640x960@240, 1080x2392@480,
      1440x3200@560 and 1280x800@240 landscape.
- [ ] Dynamic test passes and the layout lint is clean:
      `powershell -File tools\dynamic-test.ps1`
- [ ] **Release smoke** (gate 9) walks the showcase *and* every app screen
      (1000-1004) and asserts the drawing hand moves between two captures. This
      is the gate that catches an R8-dead frame callback in the shipped artifact.
- [ ] Template end-to-end: `template/` builds and the app launches.

## Release artefacts

- [ ] The merged manifest inside the shipped release APK is inspected: only
      `MainActivity` is exported as an activity; the twelve sample activities are
      `exported="false"` and are reached through `MainActivity`'s `SMOKE_SCREEN`
      extra. The IME service is exported for the platform and protected by
      `BIND_INPUT_METHOD`.
      ```powershell
      # Replace <build-tools-version> with an installed build-tools version.
      & "$env:ANDROID_HOME\build-tools\<build-tools-version>\aapt2.exe" dump xmltree --file AndroidManifest.xml app\build\outputs\apk\release\app-universal-release.apk
      ```
- [ ] **Release dry run**: dispatch `Release` on `master` with `publish=false`
      (Actions -> Release -> Run workflow). It must be green through
      `Generate checksums` and `Extract release notes`. Only then tag.
      A pipeline problem costs one run instead of one tag.
- [ ] Tag `v1.4.2` is pushed and the release workflow runs green with signed
      artifacts.
- [ ] The GitHub release contains the per-ABI APKs, the AAB and `SHA256SUMS.txt`.
- [ ] Release notes describe the highlights and point at the new adoption docs.
- [ ] Governance is current: `SECURITY.md`, `SUPPORT.md`, `CONTRIBUTING.md`,
      `docs/interop.md`, `docs/accessibility.md`, `docs/performance.md` and
      `docs/migration.md` reflect the shipped behaviour (the version banners are
      rewritten by `bump-version.ps1`; the claims are not).
- [ ] **Manual user step (not a CI gate)**: Play Console data-safety form,
      store listing, screenshots, privacy-policy URL and rollout — see
      [play-store.md](play-store.md).

## Signing secrets

- [ ] `LVGL_KEYSTORE_BASE64`, `LVGL_KEYSTORE_PASSWORD`, `LVGL_KEY_ALIAS` and
      `LVGL_KEY_PASSWORD` are set in the repository secrets.
