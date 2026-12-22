plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// GitHub says which repository is being built, so a copy of this project finds its own price file.
val repository: String = System.getenv("GITHUB_REPOSITORY") ?: "Balen920/card-scanner"
val buildNumber: Int = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1

android {
    namespace = "io.github.balen920.cardscanner"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.balen920.cardscanner"
        minSdk = 26
        targetSdk = 35
        versionCode = buildNumber
        versionName = "1.0.$buildNumber"
        buildConfigField("String", "CARD_DATA_URL", "\"https://github.com/$repository/releases/download/card-data\"")
        // Real phones only; leaving out the emulator's processors halves the size of the app.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    // The key is in the repository on purpose: builds from GitHub and from Android Studio then
    // install over each other and keep the inventory. Replace it with a private key before
    // publishing the app in a store (see README).
    signingConfigs {
        create("shared") {
            storeFile = file("signing/card-scanner.p12")
            storeType = "pkcs12"
            storePassword = "card-scanner"
            keyAlias = "card-scanner"
            keyPassword = "card-scanner"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("shared")
        }
        release {
            signingConfig = signingConfigs.getByName("shared")
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.androidx.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.work)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui)
    implementation(libs.coil.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.mlkit.text.recognition)
}
