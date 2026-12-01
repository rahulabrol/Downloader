plugins {
    // AGP 9 compiles Kotlin itself (built-in Kotlin), so no separate kotlin-android plugin.
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
    `maven-publish`
}

// Coordinates used by publishToMavenLocal and by JitPack (which overrides the group with
// com.github.<user> and the version with the git tag).
group = "com.github.abrolrahul"
version = "1.0.0"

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
        }
    }
}
