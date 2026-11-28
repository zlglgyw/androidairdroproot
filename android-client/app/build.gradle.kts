plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    // GETGUA VIRTUAL v2.1.0 (28 Nov 2026): perbaikan sentuhan layar
    // virtual — injeksi MotionEvent lengkap (PointerProperties
    // TOOL_TYPE_FINGER + PointerCoords pressure/size) + jeda waktu
    // NYATA antar event (tap 90 ms, swipe 16 langkah), supaya ketuk,
    // geser, dan fokus kolom teks jalan seperti jari asli.
    // v2.0.0: nama + paket baru (com.getgua.layarvirtual), token
    // DIHAPUS, UI baru, screen sharing.
    // namespace tetap "com.getgua.client" supaya kelas R tidak berubah;
    // applicationId-lah yang menjadi identitas install baru.
    // Aplikasi lama com.getgua.screens8 (v1.1.0) di-uninstall sesudah
    // APK ini terverifikasi.
    namespace = "com.getgua.client"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.getgua.layarvirtual"
        minSdk = 30
        targetSdk = 34
        versionCode = 6
        versionName = "2.1.0"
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
