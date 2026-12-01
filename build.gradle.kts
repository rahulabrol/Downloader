// Root build file: plugins are resolved here once and applied per module.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
    alias(libs.plugins.room) apply false
    alias(libs.plugins.spotless)
}

// Release version shared by :app and :downloader. Must be MAJOR.MINOR.PATCH.
val versionName = providers.gradleProperty("VERSION_NAME").get()
require(Regex("""\d+\.\d+\.\d+""").matches(versionName)) {
    "VERSION_NAME must be MAJOR.MINOR.PATCH (e.g. 1.4.2), was '$versionName'"
}
extra["versionName"] = versionName

// Formatting: ./gradlew spotlessApply fixes, spotlessCheck verifies. Rules live in .editorconfig.
spotless {
    kotlin {
        target("app/src/**/*.kt", "downloader/src/**/*.kt")
        ktlint(libs.versions.ktlint.get())
    }
    kotlinGradle {
        target("*.gradle.kts", "app/*.gradle.kts", "downloader/*.gradle.kts")
        ktlint(libs.versions.ktlint.get())
    }
}
