// Not part of the app. The release check installs it to have somebody to reply to.
plugins { alias(libs.plugins.android.application) }

android {
    namespace = "io.github.garemat.pretendchat"
    compileSdk = 36
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    defaultConfig {
        applicationId = "io.github.garemat.pretendchat"
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "1"
    }
}
