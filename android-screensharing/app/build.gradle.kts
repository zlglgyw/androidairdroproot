plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    // screen sharing v1.1.1 (29 Nov 2026): penonton layar virtual
    // Getgua virtual (com.getgua.layarvirtual) di HP lain.
    // + LIHAT LAYAR FISIK (CCTV via :8789/screenshot)
    // + resolusi tampilan 4x (upscale bilinear)
    // + gambar Detail mengisi semua sisa layar (bukan fixed 640).
    // TANPA token — hanya terjangkau dari tailnet privat (Tailscale).
    namespace = "com.getgua.screensharing"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.getgua.screensharing"
        minSdk = 30
        targetSdk = 34
        versionCode = 3
        versionName = "1.1.1"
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
    // Tanpa dependensi eksternal: HTTP + JSON + Bitmap dari framework.
}
