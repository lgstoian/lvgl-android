# LVGL app template

A minimal, standalone Gradle project for a new app built on the
[LVGL Android Framework](../README.md). It uses a Gradle **composite build**
so it compiles the local `lvgl-android` library before the library is published
to Maven.

## 1. Copy the template

Copy this directory to wherever you want your app to live. It can live inside
the framework repository (as a sibling of `lvgl-android`) or anywhere else.

## 2. Copy the Gradle wrapper

The wrapper is not duplicated here. If the template is still inside the
framework repository, copy it from the repository root:

```powershell
copy ..\gradlew .
copy ..\gradlew.bat .
xcopy /E /I ..\gradle\wrapper gradle\wrapper
```

If you copied the template elsewhere, copy the same files from any Gradle 8.11.1
project, or run `gradle wrapper --gradle-version 8.11.1` in this directory once
to generate them. The needed files are `gradlew`, `gradlew.bat`,
`gradle/wrapper/gradle-wrapper.jar` and
`gradle/wrapper/gradle-wrapper.properties`.

## 3. Point at the library

`gradle.properties` contains:

```properties
lvglAndroidPath=..
```

`lvglAndroidPath` must point at the **Gradle build root** that contains the
`:lvgl-android` module — in this repository that is the repository root, not
the `lvgl-android` module directory (the module directory has no
`settings.gradle.kts`). If you copied the template elsewhere, set it to the
absolute or relative path of the framework repository root, for example:

```properties
lvglAndroidPath=/path/to/android-lvgl
```

## 4. Rename the package

The template uses `com.example.lvglapp`. To rename it:

1. Rename the directory
   `app/src/main/java/com/example/lvglapp` to your package path.
2. Change `package` in `MainActivity.kt`.
3. Change `namespace` and `applicationId` in `app/build.gradle.kts`.
4. Update `android:name` in `app/src/main/AndroidManifest.xml`
   (`.MainActivity` stays relative to the namespace).

## 5. Build and run

```powershell
# Set the toolchain (see BUILDING.md in the framework repository)
$env:JAVA_HOME = "<path-to-a-jdk-17>"
$env:ANDROID_HOME = "<path-to-the-android-sdk>"

.\gradlew.bat assembleDebug --no-daemon
adb install -r app\build\outputs\apk\debug\app-debug.apk
adb shell am start -n com.example.lvglapp/.MainActivity
```

Prerequisites: JDK 17, Android SDK API 24+ (compiled against API 36), Android
NDK r26b and CMake 3.22.1 (needed to build the library's native code).

## What's inside

| File | Purpose |
|------|---------|
| `settings.gradle.kts` | Repositories plus the `includeBuild` composite build |
| `gradle.properties` | `lvglAndroidPath`, AndroidX and JVM settings |
| `build.gradle.kts` | AGP 8.10.1 / Kotlin 1.9.22 plugin versions, `apply false` |
| `app/build.gradle.kts` | App module, API 24–36, Java 17, library + appcompat |
| `app/src/main/java/.../MainActivity.kt` | `LvglActivity` subclass showing an LVGL screen |
| `app/src/main/res/values/themes.xml` | AppCompat DayNight NoActionBar theme |

## 6. Prepare the Play release

The template is release-ready by default; these are the remaining human steps.

| Requirement | Where |
|-------------|-------|
| Release signing | `-Plvgl.keystore=... -Plvgl.key.alias=...` or the `LVGL_KEYSTORE*` environment variables, exactly like the sample app. Without a keystore the release falls back to the debug key (fine for a local build, not for Play). |
| Minified release | `isMinifyEnabled = true` + `isShrinkResources = true` in `app/build.gradle.kts`. The library's consumer ProGuard rules keep the JNI bridge. |
| Backup and device transfer | `res/xml/backup_rules.xml` and `res/xml/data_extraction_rules.xml`. |
| Per-app languages | `res/xml/locales_config.xml` (referenced by `android:localeConfig`). |
| Open-source disclosure | `LicensesActivity.kt`, reachable from the home screen. |
| Privacy policy | `PRIVACY.md` — host it at a public HTTPS URL and paste the URL into the Play Console. |

The framework's `PlayComplianceGuardTest` and `TemplatePlayComplianceGuardTest`
check this project as a module (permissions, `targetSdk`, 64-bit ABIs, R8,
backup/locale XML, licences screen, `PRIVACY.md`). The rules live in `PlayRules`
(`build-logic`, package `com.lvgl.android.build.play`).

A copied app that applies the `com.lvgl.android.app` plugin can run the same
gate itself with `./gradlew playCompliance` after declaring what it adds:

```kotlin
playCompliance {
    allowedPermissions = listOf("android.permission.INTERNET")
    requiredFiles = listOf("PRIVACY.md")
    requiredActivityFile = "app/src/main/java/com/example/lvglapp/LicensesActivity.kt"
}
```

A new permission must be listed there (and in the framework's
`TemplatePlayComplianceGuardTest` when the template itself gains one).

Build the release you would upload with:

```powershell
.\gradlew.bat -p template assembleRelease --no-daemon
.```

## After the library is published

The dependency `com.lvgl.android:lvgl-android:1.5.0` is the same coordinate the
composite build substitutes locally. Once the library is published to a Maven
repository, add that repository to `dependencyResolutionManagement` and remove
the `includeBuild` block — the app keeps building unchanged.

## Mixing LVGL with a normal Android app

The template's `MainActivity` is an `LvglActivity` (a whole LVGL screen). If
your app is mostly Compose/XML, you do not have to change that: add an
`LvglSurfaceView` to a plain Activity/Fragment layout or a Compose
`AndroidView` for just one feature, and keep your existing navigation. Native
Android views can also be composited above the LVGL surface — the sample's
camera preview is the working proof. See [docs/interop.md](../docs/interop.md).

Adopting or exiting is incremental; see [docs/migration.md](../docs/migration.md).
TalkBack coverage is limited to `LvglUi` app screens — see
[docs/accessibility.md](../docs/accessibility.md) before committing a whole
screen to LVGL.

## Next steps

- [Quickstart](../docs/quickstart.md) — your first screen, input, theme, build.
- [Public API reference](../docs/public-api.md) — every class in `com.lvgl.android`.
- [Support policy](../SUPPORT.md) and [security reporting](../SECURITY.md).
