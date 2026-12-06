plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.smsserver"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.smsserver"
        minSdk = 26
        targetSdk = 34
        versionCode = 2
        versionName = "2.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    // Eşleştirme QR kodunu üretmek için (sadece QR çizimi, ağ yok)
    implementation("com.google.zxing:core:3.5.3")
}
