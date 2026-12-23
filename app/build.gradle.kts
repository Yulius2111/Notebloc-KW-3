plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.kataklik.notebloc"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.kataklik.notebloc"
        minSdk = 24
        targetSdk = 34
        versionCode = 33
        versionName = "33"
        ndk { abiFilters += listOf("arm64-v8a") }   // hanya 64-bit ARM: APK kecil
    }

    // Kunci tetap di repo (keystore/debug.keystore). JANGAN diganti/dibuat ulang:
    // tanda tangan berbeda = Android menolak update di atas versi yang sudah terpasang.
    signingConfigs {
        create("release") {
            storeFile = rootProject.file("keystore/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    implementation("org.opencv:opencv:4.9.0")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    // Kamera dalam aplikasi (satu / banyak foto, flash)
    implementation("androidx.camera:camera-core:1.3.4")
    implementation("androidx.camera:camera-camera2:1.3.4")
    implementation("androidx.camera:camera-lifecycle:1.3.4")
    implementation("androidx.camera:camera-view:1.3.4")
    implementation("io.coil-kt:coil-compose:2.7.0")

    // OCR offline (model Latin ter-bundle: Inggris + Indonesia), BUKAN versi Google Play Services
    implementation("com.google.mlkit:text-recognition:16.0.1")
    // Login Google + izin Drive (Authorization API); permintaan Drive sendiri lewat HTTP biasa tanpa pustaka tambahan
    implementation("com.google.android.gms:play-services-auth:21.2.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.8.1")
}
