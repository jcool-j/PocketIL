plugins {
    id("com.android.application")
    kotlin("android")
}

android {
    namespace = "io.github.jcool_j.pocketil"
    compileSdk = 35

    testOptions.unitTests.isIncludeAndroidResources = true

    defaultConfig {
        applicationId = "io.github.jcool_j.pocketil"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        minSdk = 26
        targetSdk = 35
        versionCode = 16
        versionName = "0.7.2"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // graphhopper-core uses Java 11+ library APIs; desugar for minSdk 26.
        isCoreLibraryDesugaringEnabled = true
    }

    // Release signing: CI injects POCKETIL_KEYSTORE (+ passwords) from repo
    // secrets. Without them the release build falls back to the debug key so
    // local and CI builds never break.
    signingConfigs {
        create("release") {
            val ksPath = System.getenv("POCKETIL_KEYSTORE")
            if (!ksPath.isNullOrEmpty() && file(ksPath).exists()) {
                storeFile = file(ksPath)
                storePassword = System.getenv("POCKETIL_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("POCKETIL_KEY_ALIAS") ?: "pocketil"
                keyPassword = System.getenv("POCKETIL_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // Speed & size: strip unused code/resources from the release APK.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            val ksPath = System.getenv("POCKETIL_KEYSTORE")
            signingConfig = if (!ksPath.isNullOrEmpty() && file(ksPath).exists())
                signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }

    // Per-ABI APKs: each download carries only one native MapLibre binary,
    // cutting APK size roughly in half.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = true
        }
    }
}

dependencies {
    androidTestImplementation("androidx.test:runner:1.6.2")
    // On-device verification: runs DirectoryDb against the REAL data-release db
    // through the real android.database SQLite (Robolectric native runtime).
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.13")
    testImplementation("androidx.test:core:1.6.1")
    // Host-side real sqlite with FTS5+R-Tree for DbValidationTest fixtures
    testImplementation("org.xerial:sqlite-jdbc:3.46.1.3")

    // MapLibre GL Native - renders the offline israel_map.pmtiles vector map
    implementation("org.maplibre.gl:android-sdk:11.13.5")
    // Bundled SQLite with FTS5 + R-Tree: stock Android/MIUI SQLite lacks both
    // modules and crashed every directory query (0.3.0-0.4.0 crashes).
    implementation("androidx.sqlite:sqlite-bundled:2.7.1")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Offline routing engine (nav/RoutingManager). Version MUST match
    // pipeline/routing/pom.xml - the graph format is version-locked.
    // janino is excluded: custom-model compilation cannot run on Android and
    // the app never compiles models (see RoutingManager's DeviceCarWeighting).
    implementation("com.graphhopper:graphhopper-core:9.1") {
        exclude(group = "org.codehaus.janino")
    }
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")

    // Unit tests (app/src/test): SearchRanker ranking strategy.
    testImplementation("junit:junit:4.13.2")
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// Note: PKCS12 keystores use one password for both store and key, so the
// KEYSTORE_PASSWORD and KEY_PASSWORD repo secrets hold the same value.
