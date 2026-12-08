plugins {
    id("com.android.application")
    kotlin("android")
}

android {
    namespace = "io.github.jcool_j.pocketil"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.jcool_j.pocketil"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }
}

dependencies {
    // MapLibre GL Native - renders the offline israel_map.pmtiles vector map
    implementation("org.maplibre.gl:android-sdk:11.5.2")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}
