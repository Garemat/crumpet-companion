// A separate install on purpose: it can read and press anything on screen, so it holds nothing else (no internet, no microphone, no messages).
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "io.github.garemat.crumpet.hands"
    compileSdk = 36
    defaultConfig {
        applicationId = "io.github.garemat.crumpet.hands"
        minSdk = 34  // typing straight into whatever has the cursor (33), and a picture of one window (34)
        targetSdk = 36
        versionCode = 1
        versionName = "1"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
    sourceSets["main"].java.srcDir("../shared/src/main/java")
}
