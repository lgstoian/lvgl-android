// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Release keystore: supplied by the same properties and environment variables
// as the sample app (-Plvgl.keystore=..., LVGL_KEYSTORE, ...). Without one the
// release build falls back to the debug key, so `assembleRelease` works before
// a Play signing key exists; do not upload a debug-keyed build to Play.
val lvglKeystore = project.findProperty("lvgl.keystore") as? String
    ?: System.getenv("LVGL_KEYSTORE")
val lvglKeystorePassword = project.findProperty("lvgl.keystore.password") as? String
    ?: System.getenv("LVGL_KEYSTORE_PASSWORD")
val lvglKeyAlias = project.findProperty("lvgl.key.alias") as? String
    ?: System.getenv("LVGL_KEY_ALIAS")
val lvglKeyPassword = project.findProperty("lvgl.key.password") as? String
    ?: System.getenv("LVGL_KEY_PASSWORD")
val keystoreFile = if (lvglKeystore.isNullOrBlank()) null else rootProject.file(lvglKeystore)
if (keystoreFile != null && !keystoreFile.exists()) {
    throw GradleException("Release keystore not found: ${keystoreFile.absolutePath}")
}
val hasReleaseKeystore = keystoreFile != null

android {
    namespace = "com.example.lvglapp"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.example.lvglapp"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"

        // The framework builds these two ABIs. x86_64 keeps an emulator
        // installable; Play ignores ABIs a device cannot run.
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }

        // Ship English only until you add translations: appcompat alone carries
        // ~80 locales (~4 MB). Remove this when the app is localised, and keep
        // it in step with res/xml/locales_config.xml.
        resourceConfigurations += "en"
    }

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = keystoreFile
                storePassword = lvglKeystorePassword
                keyAlias = lvglKeyAlias
                keyPassword = lvglKeyPassword
            }
        }
    }

    buildTypes {
        release {
            signingConfig = if (hasReleaseKeystore) {
                signingConfigs.getByName("release")
            } else {
                // Local release builds only; replace with a Play upload key.
                signingConfigs.getByName("debug")
            }
            // Google Play expects a minified release: smaller download and no
            // unobfuscated code. The library ships consumer ProGuard rules, so
            // its JNI entry points and public classes survive R8; the template's
            // own rules live in app/proguard-rules.pro.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        // java.time, streams and the other desugared APIs work on API 24+.
        // Without this, anything that touches LocalTime/Instant crashes below
        // API 26 (Android 7) even though minSdk says 24.
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        jniLibs {
            // Compress the native library inside the APK: a smaller download at
            // the cost of a slightly larger installed footprint.
            useLegacyPackaging = true
        }
    }
}

dependencies {
    // The composite build substitutes this coordinate with the local
    // :lvgl-android project. After the library is published to Maven, the
    // same coordinate resolves from the repository without the includeBuild.
    implementation("com.lvgl.android:lvgl-android:1.5.0")

    // LvglActivity extends AppCompatActivity and the manifest theme is an
    // AppCompat DayNight theme, so appcompat must be on the app classpath.
    implementation("androidx.appcompat:appcompat:1.6.1")

    // Core-library desugaring for API 24-25 (see compileOptions).
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
}
