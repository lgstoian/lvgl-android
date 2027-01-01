# Google Play readiness checklist

Maps the project to Google Play's published requirements for v1.5.1. The
machine-checkable items are enforced by `PlayComplianceGuardTest`. **The gates
check project-side artifacts only: Play Console forms, the store listing and
the privacy-policy URL remain a manual user step.**

## Target API level

- **Requirement**: new apps and app updates must target Android 16 (API 36) or
  higher (from 31 August 2026).
- **Project**: `targetSdk = 36` in `app/build.gradle.kts`. ✓

## 64-bit

- **Requirement**: apps with native libraries must ship 64-bit versions.
- **Project**: `arm64-v8a` and `x86_64` ABIs.

## 16 KB page size

- **Requirement**: from November 2025 Play requires native libraries that are
  aligned to 16 KB memory pages (Android 15+ devices). `lld` keeps 4 KB
  alignment by default, so this is a link flag, not a source change.
- **Project**: `lvgl-android/src/main/cpp/CMakeLists.txt` links with
  `-Wl,-z,max-page-size=16384`. Verify a build with:

  ```powershell
  & "$env:ANDROID_HOME\ndk\26.1.10909125\toolchains\llvm\prebuilt\windows-x86_64\bin\llvm-readelf.exe" -l <path-to-liblvgl_android.so> | Select-String LOAD
  ```

  Every `LOAD` line must end in `0x4000` (16 KB), not `0x1000`. Lint reports
  `Aligned16KB` when it is missing, and `verify.ps1` runs `lintDebug`. ✓

## App bundle and signing

- **Requirement**: new apps must be uploaded as an AAB, signed with an upload
  key enrolled in Play App Signing.
- **Project**: `assembleRelease` builds the APKs, then
  `bundleRelease -Plvgl.bundleNoSplits=true` builds the AAB that Play receives;
  the release workflow signs with the `LVGL_KEYSTORE*` secrets. ✓

## Runtime permissions

- **Requirement**: dangerous permissions must be requested at runtime and the
  app must handle denial.
- **Project**: `CAMERA` is requested at runtime by the camera sample; the app is
  fully usable without it. ✓

## Data safety and privacy policy

- **Requirement**: declare data collection in the Play Console and publish a
  privacy policy.
- **Project**: the app collects no personal data; see [PRIVACY.md](../PRIVACY.md).
  Device facts are read locally and never leave the device. ✓

## Backup and device transfer

- **Requirement**: apps targeting Android 12+ must declare what is included in
  backup and D2D transfer.
- **Project**: `backup_rules.xml` and `data_extraction_rules.xml` opt out. ✓

## Predictive back

- **Requirement**: apps must not break the system back gesture; apps targeting
  Android 15+ are expected to support predictive back.
- **Project**: `android:enableOnBackInvokedCallback="true"`; `LvglActivity` uses
  `OnBackPressedDispatcher`. ✓

## Multi-window and large screens

- **Requirement**: apps must not crash or misbehave in multi-window and should
  support large screens.
- **Project**: `android:resizeableActivity="true"`, configuration changes are
  handled in place, and the UI scales by density. ✓

## Package visibility

- **Requirement**: apps that query other apps must declare `<queries>`.
- **Project**: the launcher sample declares the `MAIN` / `LAUNCHER` intent. ✓

## Safer intents (Android 16)

- **Requirement**: explicit intents must match the target component's intent
  filter.
- **Project**: all internal navigation uses explicit component intents. ✓

## Open-source notices

- **Requirement**: apps must disclose the licences of the open-source software
  they use.
- **Project**: the in-app **Open source licenses** screen (LVGL, AndroidX,
  Kotlin). ✓

## The template is held to the same gate

`template/` is a module of its own for the Play gate, not a copy of the
sample app's rules. `TemplatePlayComplianceGuardTest` runs
`PlayRules.detectViolations()` (in `build-logic`, package
`com.lvgl.android.build.play`) with `PlayModule(prefix = "template/",
allowedPermissions = emptySet())`, so the template is checked for:

- `targetSdk` >= 36, `arm64-v8a` + `x86_64` ABIs, R8 and resource shrinking;
- `dataExtractionRules`, `fullBackupContent`, `localeConfig`,
  `enableOnBackInvokedCallback`, `resizeableActivity`;
- an exact permission set (the template declares none);
- the backup/extraction/locale XML files, a `licenses_text` string and a
  reachable `LicensesActivity`, and a `PRIVACY.md`;
- exported flags that match the intent filters.

Because every path is prefixed, the template gate cannot pass on the sample
app's files (a canary asserts that). [BC-043]

`tools/verify.ps1` also builds `template/` as a **release** (`-p template
:app:assembleRelease`), which is the only proof that the library's consumer
ProGuard rules keep the JNI bridge in a new app and that the template's
signing/minify configuration works.

## Consumer apps: the `playCompliance` task

A consumer app is held to the same rules by the same code. The
`com.lvgl.android.app` plugin registers a `playCompliance` extension and a
`playCompliance` task in the verification group:

```kotlin
// app/build.gradle.kts
playCompliance {
    allowedPermissions = listOf("android.permission.INTERNET")
    requiredFiles = listOf("PRIVACY.md")
    requiredActivityFile = "app/src/main/java/com/example/LicensesActivity.kt"
}
```

`./gradlew playCompliance` fails with the file and the reason for every
violation; a missing manifest or `build.gradle.kts` is an error, never a pass.
The framework's own `PlayComplianceGuardTest` and
`TemplatePlayComplianceGuardTest` call the same detector, and
`GuardCanaryTest` feeds it broken fixtures, so a rule change reaches the
sample, the template and every consumer module at once. [BC-051]

## Quality

- No crashes or ANRs: `tools/dynamic-test.ps1` walks every screen and fails only
  when a log line names the sample app — an ANR in `com.lvgl.sample`, a native
  tombstone (`>>> com.lvgl.sample <<<`), or a Java crash in the app process.
  Broad markers such as bare `FATAL`, `SIGSEGV` or `start timeout` match
  system-process noise on the unaccelerated CI emulator and are deliberately not
  used. `DynamicHarnessGuardTest` and `GuardRules.detectUnscopedCrashPattern`
  keep the pattern honest. [BC-036]
- No excessive permissions: only the optional `CAMERA` permission.
- Minimum attack surface: only `MainActivity` is exported as an activity; the
  ten sample activities are `exported="false"` and have no intent filters. The
  IME sample service is exported because an input method must be, and is
  protected by the platform `BIND_INPUT_METHOD` permission. [BC-035]
- No deceptive behaviour: the app does what the listing describes.

## Release artifact verification

The gates operate on what actually ships, not just the debug build: [BC-037]

- **Release smoke**: CI installs and launches the release APK, walks the screens
  and fails on an app-scoped crash; the release workflow blocks on this smoke.
  `tools/dynamic-test.ps1 -ApkPath <release APK>` runs the same walk locally.
- **ABI presence**: `tools/size-report.ps1` fails when an expected per-ABI release
  APK is missing, in addition to enforcing the size budget. [BC-031]
- **R8 / JNI survival**: the runtime walk proves native initialisation succeeds
  after R8 shrinking and repackaging — a debug-only green is not evidence that
  the shipped artifact starts.
- **Shipped manifest**: inspect the merged manifest inside the release APK, not
  just the source, to confirm only the intended activity is exported.
- **Toolchain alignment**: AGP 8.10.1 and Gradle 8.11.1 are used so
  compileSdk/targetSdk 36 is officially supported, and a Gradle check fails on an
  AGP/SDK mismatch.
- **Emulator coverage**: CI emulator jobs use API 36 as the primary image, with
  API 34 diagnostic fallbacks.

## Manual Play Console steps (not covered by any gate)

The repository can produce a signed, verified AAB; it cannot configure your
Play Console account. A human must still:

1. Create/select the app and complete the **data-safety form** honestly (the
   sample collects no personal data; see [PRIVACY.md](../PRIVACY.md)).
2. Publish the privacy policy and paste its URL into the listing.
3. Write the store listing: title, short/full description, screenshots and
   graphics (the local screenshots are documentation assets, not a substitute).
4. Upload the signed AAB, complete the release notes and choose the rollout.
5. Enrol the upload key in Play App Signing and keep backups of the signing
   material (`LVGL_KEYSTORE*` secrets are used by the release workflow).
6. Review the target-API declaration and any country/device restrictions.

If the app exposes TalkBack behaviour, describe its actual coverage honestly:
the node provider covers `LvglUi` app screens only ([accessibility.md](accessibility.md)).

## Release checklist

1. `tools/bump-version.ps1 -Version X.Y.Z`
2. Update `CHANGELOG.md`.
3. Confirm AGP 8.10.1 / Gradle 8.11.1 officially support the target API (36) —
   the Gradle AGP/SDK check must pass, with no mismatch warning.
4. `./gradlew assembleRelease --no-daemon`, then
   `./gradlew bundleRelease -Plvgl.bundleNoSplits=true --no-daemon` (signed with
   the upload key). The bundle step disables ABI splits because `bundleRelease`
   fails when splits and R8 resource shrinking are both enabled; per-ABI APKs
   still come from `assembleRelease`, and the AAB is what Play receives.
5. `powershell -File tools\size-report.ps1` — fails if an expected ABI APK is missing.
6. `powershell -File tools\dynamic-test.ps1 -ApkPath <release universal APK>` —
   release smoke; CI and the release workflow block publishing on this step, so
   a green `assembleRelease` alone does not prove the AAB is shippable.
7. Inspect the merged manifest inside the shipped release APK: only
   `MainActivity` may be exported as an activity; the ten sample activities are
   `exported="false"` and are reached through `MainActivity`'s `SMOKE_SCREEN`
   extra. The IME service is exported for the platform and protected by
   `BIND_INPUT_METHOD`.
8. Upload the AAB to the Play Console.
9. Complete the data-safety form and link [PRIVACY.md](../PRIVACY.md).
10. Verify the device catalogue (phones, tablets, foldables).
