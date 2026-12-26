plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val build = (System.getenv("BUILD") ?: "1").toInt()

android {
    namespace = "com.designer1974.albadicaccia"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.designer1974.albadicaccia"
        minSdk = 24
        targetSdk = 35
        versionCode = build
        versionName = "1.0.$build"
    }
    // Il gioco (HTML + Three.js) sta in assets/gioco, nella cartella principale.
    sourceSets["main"].assets.srcDir("../assets")
    // Firma sempre uguale: ogni nuova versione si installa sopra la vecchia.
    signingConfigs {
        create("devoo") {
            storeFile = rootProject.file(".github/test-signing.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("devoo")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
