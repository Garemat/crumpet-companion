import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Version derives from the latest v* git tag (the release workflow tags before building).
fun gitVersionName(): String = try {
    val p = ProcessBuilder("git", "describe", "--tags", "--match", "v*", "--abbrev=0")
        .directory(rootProject.projectDir).redirectErrorStream(true)
        // A Gradle daemon started by a git hook keeps an empty GIT_DIR, and git then finds no tags.
        .apply { environment().keys.removeAll { it.startsWith("GIT_") } }
        .start()
    val out = p.inputStream.bufferedReader().readLine()?.trim() ?: ""
    p.waitFor()
    if (out.startsWith("v")) out.removePrefix("v") else "0.1.0"
} catch (e: Exception) {
    "0.1.0"
}

fun gitVersionCode(): Int {
    val parts = gitVersionName().split(".")
    val major = parts.getOrNull(0)?.toIntOrNull() ?: 0
    val minor = parts.getOrNull(1)?.toIntOrNull() ?: 1
    val patch = parts.getOrNull(2)?.toIntOrNull() ?: 0
    return major * 10000 + minor * 100 + patch
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "io.github.garemat.crumpet"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.garemat.crumpet"
        minSdk = 26          // Health Connect + variable fonts
        targetSdk = 36
        versionCode = gitVersionCode()
        versionName = gitVersionName()
        // The phone is arm64. x86_64 is for the virtual phone, so the release check runs the very file that ships.
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    signingConfigs {
        create("release") {
            val keystorePath = System.getenv("KEYSTORE_PATH")
            if (!keystorePath.isNullOrBlank()) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        // Test builds install alongside the released app.
        debug {
            applicationIdSuffix = ".test"
        }
        release {
            isMinifyEnabled = false
            // Signed only when the keystore env is present (the release workflow); local
            // release builds without it stay unsigned but still compile.
            signingConfigs.findByName("release")?.takeIf { it.storeFile != null }?.let {
                signingConfig = it
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    sourceSets["main"].java.srcDir("../shared/src/main/java")  // used by :hands too
    buildFeatures {
        compose = true
        buildConfig = true
    }
    kotlin {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }
}

// Test builds get sent to the phone by hand: compressing the speech library gets them under the 30 MB limit.
androidComponents {
    onVariants(selector().withBuildType("debug")) { it.packaging.jniLibs.useLegacyPackaging.set(true) }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.navigation.compose)

    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.websockets)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)

    implementation(libs.androidx.health.connect)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.coil.compose)
    implementation(libs.tensorflow.lite)
    implementation(libs.onnxruntime.android)      // the noise remover for the wake word
    testImplementation(libs.onnxruntime.jvm)      // the same thing for the tests, which run on a PC

    // Spotify App Remote (wake_spotify action) — vendored AAR; Spotify doesn't publish
    // it to Maven (github.com/spotify/android-sdk releases). Gson is its wire dep.
    implementation(files("libs/spotify-app-remote-release-0.8.0.aar"))
    implementation(libs.gson)
    implementation("com.spotify.android:auth:5.0.0")  // its approval page, for the one-time setup

    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
}
