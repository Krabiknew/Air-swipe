plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.airswipe"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.airswipe"
        minSdk = 26
        targetSdk = 34
        versionCode = 3
        versionName = "3.0"
        // real phones only: keeps the download small
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }
    // Same key for every build, so new versions install over old ones.
    // (A personal hobby key, not a secret.)
    signingConfigs {
        create("shared") {
            storeFile = file("airswipe.keystore")
            storePassword = "airswipe"
            keyAlias = "airswipe"
            keyPassword = "airswipe"
        }
    }
    buildTypes {
        debug { signingConfig = signingConfigs.getByName("shared") }
        release { isMinifyEnabled = false; signingConfig = signingConfigs.getByName("shared") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    // MediaPipe memory-maps the model, so it must not be compressed
    androidResources { noCompress += "task" }
}

dependencies {
    implementation(project(":engine"))
    val camerax = "1.3.4"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.lifecycle:lifecycle-service:2.7.0")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.mediapipe:tasks-vision:0.10.14")
}
