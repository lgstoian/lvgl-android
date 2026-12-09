# Release checklist

Use this before tagging `v1.3.1` (2026-12-09). Every project-side item is
verifiable with a command; Play Console work is a manual user step (see below).

## Version

- [ ] `gradle.properties`: `lvgl.versionCode=5` and `lvgl.versionName=1.3.1`
      (single source of truth; both modules read them).
      ```powershell
      pwsh tools/bump-version.ps1 -Version 1.3.1 -VersionCode 5   # macOS/Linux
      powershell -File tools\bump-version.ps1 -Version 1.3.1 -VersionCode 5   # Windows
      ```
- [ ] `CHANGELOG.md`: the `[1.3.1] - 2026-12-09` section is filled in and dated.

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
- [ ] `.\gradlew.bat lintVitalRelease --no-daemon` passes.
- [ ] `pwsh tools/size-report.ps1` reports every APK under budget and fails if an
      expected ABI APK is missing.
- [ ] The AAB (the artifact Play receives) and all per-ABI APKs are produced.

## Tests

- [ ] Unit, guard and plugin tests pass:
      `.\gradlew.bat :lvgl-android:testDebugUnitTest :app:testDebugUnitTest :build-logic:test`
- [ ] Integration wiring guards pass: `IntegrationGuardTest`, `V130GuardTest` and
      the `GuardCanaryTest` canaries for the twelve wiring detectors
      (multiwindow/PiP, gestures, performance sink, launcher receiver,
      accessibility announcements, camera permission, UI event bridge,
      motion install, native motion setter, scroll throw, camera active-array
      aspect, camera aspect listener). [BC-037]
- [ ] Hybrid sample builds and is reachable: `HybridSampleActivity` is
      `exported="false"` and mixes `LvglSurfaceView` with native views.
- [ ] Camera preview aspect comes from `displayAspect` /
      `setDisplayAspectListener` (active array + `CaptureResult` crop), and
      tap-to-cycle enumerates logical and physical camera ids.
- [ ] Accessibility node provider is exercised on a device/emulator for an
      `LvglUi` app screen (id ≥ 1000); scope and fallback match
      `docs/accessibility.md`.
- [ ] Dynamic test passes and the layout lint is clean:
      `powershell -File tools\dynamic-test.ps1`
- [ ] Release APK smoke passes (CI and the release workflow block publishing on
      it):
      `powershell -File tools\dynamic-test.ps1 -ApkPath app\build\outputs\apk\release\app-universal-release.apk`
- [ ] Template end-to-end: `template/` builds and the app launches.

## Release artefacts

- [ ] The merged manifest inside the shipped release APK is inspected: only
      `MainActivity` is exported as an activity; the ten sample activities are
      `exported="false"` and are reached through `MainActivity`'s `SMOKE_SCREEN`
      extra. The IME service is exported for the platform and protected by
      `BIND_INPUT_METHOD`.
      ```powershell
      # Replace <build-tools-version> with an installed build-tools version.
      & "$env:ANDROID_HOME\build-tools\<build-tools-version>\aapt2.exe" dump xmltree --file AndroidManifest.xml app\build\outputs\apk\release\app-universal-release.apk
      ```
- [ ] Tag `v1.3.1` is pushed and the release workflow runs green with signed
      artifacts.
- [ ] The GitHub release contains the per-ABI APKs, the AAB and `SHA256SUMS.txt`.
- [ ] Release notes describe the highlights and point at the new adoption docs.
- [ ] Governance is current: `SECURITY.md`, `SUPPORT.md`, `CONTRIBUTING.md`,
      `docs/interop.md`, `docs/accessibility.md`, `docs/performance.md` and
      `docs/migration.md` reflect the shipped behaviour.
- [ ] **Manual user step (not a CI gate)**: Play Console data-safety form,
      store listing, screenshots, privacy-policy URL and rollout — see
      [play-store.md](play-store.md).

## Signing secrets

- [ ] `LVGL_KEYSTORE_BASE64`, `LVGL_KEYSTORE_PASSWORD`, `LVGL_KEY_ALIAS` and
      `LVGL_KEY_PASSWORD` are set in the repository secrets.
