// The app itself. Step 2a: record, then turn speech into text on the phone (Whisper).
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
        versionCode = 28
        versionName = "0.13.0"
        ndk { abiFilters += listOf("arm64-v8a") }   // Galaxy phones are 64-bit ARM
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    // Unpacks the .tar.bz2 speech-model download.
    implementation("org.apache.commons:commons-compress:1.26.2")
}
