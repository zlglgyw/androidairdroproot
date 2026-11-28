plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    // GABUNGAN v1.1.0 (28 Nov 2026): aplikasi ini sekarang berisi getgua
    // client + 8 layar virtual. namespace tetap "com.getgua.client" supaya
    // kelas R tidak berubah; applicationId-lah yang menjadi identitas
    // install baru (com.getgua.screens8) — client lama :8766 di-uninstall
    // sesudah APK gabungan ini terverifikasi.
    namespace = "com.getgua.client"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.getgua.screens8"
        minSdk = 30
        targetSdk = 34
        versionCode = 4
        versionName = "1.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    // Sengaja tanpa dependensi eksternal: semua API yang dipakai
    // (HTTP server hand-rolled, org.json, Accessibility, Bitmap)
    // tersedia di framework Android + stdlib Kotlin.
}
