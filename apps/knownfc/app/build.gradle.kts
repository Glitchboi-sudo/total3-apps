plugins {
    id("com.android.application")
}

android {
    namespace = "cc.iwakura.knownfc"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "cc.iwakura.knownfc"
        // The only target is the Clip Total 3 running AOSP 15 (API 35); see docs/DEVICE.md.
        minSdk = 35
        targetSdk = 35
        versionCode = 1
        versionName = "0.0.1-probe"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
