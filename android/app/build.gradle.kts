// The app itself. Step 1: record from the microphone (no AI yet).
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.concha.dictation"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.concha.dictation"
        minSdk = 33          // Android 13 and newer (your S23 is well above this)
        targetSdk = 34
        versionCode = 1
        versionName = "0.1"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
