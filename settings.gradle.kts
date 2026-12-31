pluginManagement {
    // Included build that provides the com.lvgl.android.app scaffolding plugin.
    includeBuild("build-logic")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

// The framework's own guard tests run the same Play rules the consumer plugin
// applies, so the included build is also a test dependency (single source).
includeBuild("build-logic") {
    dependencySubstitution {
        substitute(module("com.lvgl.android:build-logic")).using(project(":"))
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "LvglAndroid"
include(":app")
include(":lvgl-android")
