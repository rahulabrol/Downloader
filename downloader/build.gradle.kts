plugins {
    // AGP 9 compiles Kotlin itself (built-in Kotlin), so no separate kotlin-android plugin.
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
    `maven-publish`
}

// Maven coordinates: com.github.rahulabrol:downloader:<VERSION_NAME>. The version is the shared
// release version (gradle.properties, or the git tag on CI).
group = "com.github.rahulabrol"
version = rootProject.extra["versionName"] as String

kotlin {
    // Every public declaration must say so: keeps the library's API surface deliberate.
    explicitApi()
}

room {
    // Exported schemas are committed so future migrations can be tested against them.
    schemaDirectory("$projectDir/schemas")
}

android {
    namespace = "com.downloader.core"

    compileSdk {
        version = release(libs.versions.compileSdk.get().toInt())
    }

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Library resources must not collide with the host app's; lint enforces the prefix.
    resourcePrefix = "downloader_"

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    sourceSets {
        // Lets MigrationTestHelper read the exported Room schemas.
        getByName("androidTest").assets.directories.add("$projectDir/schemas")
    }

    testOptions {
        // Instrumented tests run in their own test APK, which needs the target SDK to install.
        targetSdk = libs.versions.targetSdk.get().toInt()
    }

    lint {
        // Lint judges target-SDK rules against the SDK apps actually build with.
        targetSdk = libs.versions.targetSdk.get().toInt()
        abortOnError = true
        warningsAsErrors = true
        checkTestSources = true
        disable += setOf("GradleDependency", "AndroidGradlePluginVersion", "NewerVersionAvailable")
    }

    publishing {
        singleVariant("release") {
            withSourcesJar()
        }
    }
}

dependencies {
    // In the public API (DownloaderConfig takes an OkHttpClient, flows everywhere).
    api(libs.okhttp)
    api(libs.kotlinx.coroutines.android)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.startup)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.timber)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)

    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(libs.androidx.work.testing)
    androidTestImplementation(libs.okhttp.mockwebserver)
}

publishing {
    publications {
        register<MavenPublication>("release") {
            artifactId = "downloader"
            afterEvaluate { from(components["release"]) }
            pom {
                name.set("Downloader")
                description.set("Background download library for Android: resumable, batched, WorkManager + Room.")
                url.set("https://github.com/rahulabrol/Downloader")
                scm {
                    url.set("https://github.com/rahulabrol/Downloader")
                    connection.set("scm:git:https://github.com/rahulabrol/Downloader.git")
                }
            }
        }
    }
    repositories {
        // GitHub Packages for this repository. CI passes GITHUB_ACTOR / GITHUB_TOKEN; locally, set
        // gpr.user and gpr.key (a token with write:packages) in ~/.gradle/gradle.properties.
        maven {
            name = "GitHubPackages"
            url = uri("https://maven.pkg.github.com/rahulabrol/Downloader")
            credentials {
                username = providers.gradleProperty("gpr.user").orElse(providers.environmentVariable("GITHUB_ACTOR")).orNull
                password = providers.gradleProperty("gpr.key").orElse(providers.environmentVariable("GITHUB_TOKEN")).orNull
            }
        }
    }
}
