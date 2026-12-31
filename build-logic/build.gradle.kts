// `kotlin-dsl` compiles this build logic with the Kotlin version embedded in
// Gradle 8.11.1 (Dokka 1.9.20); generated modules pin Kotlin 1.9.22 to match the root
// build.
plugins {
    `kotlin-dsl`
}

// Coordinates the framework's own test dependencies use to consume the Play
// compliance rules from this included build.
group = "com.lvgl.android"
version = "1.0"

repositories {
    mavenCentral()
    google()
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation(gradleTestKit())
}

gradlePlugin {
    plugins {
        create("lvglApp") {
            id = "com.lvgl.android.app"
            implementationClass = "com.lvgl.android.build.LvglAppPlugin"
        }
    }
}
