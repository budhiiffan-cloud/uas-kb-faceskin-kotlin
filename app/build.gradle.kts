plugins {
    id("com.android.application")
}

android {
    namespace = "iffan.budhi.deteksiwajah"
    compileSdk = 35

    defaultConfig {
        applicationId = "iffan.budhi.deteksiwajah"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"

        buildConfigField("String", "SUPABASE_URL", "\"https://fzwstualhaagxatczvhk.supabase.co\"")
        buildConfigField(
            "String",
            "SUPABASE_KEY",
            "\"sb_publishable_sxq28P0WMtlCnqHb8dui8w_j8FNOcvc\""
        )
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    androidResources {
        noCompress += "tflite"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Deteksi wajah on-device (Google ML Kit)
    implementation("com.google.mlkit:face-detection:16.1.7")

    // Inferensi TFLite on-device
    implementation("org.tensorflow:tensorflow-lite:2.16.1")

    // CameraX untuk live preview kamera langsung di kotak foto
    val cameraxVersion = "1.4.1"
    implementation("androidx.camera:camera-core:$cameraxVersion")
    implementation("androidx.camera:camera-camera2:$cameraxVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraxVersion")
    implementation("androidx.camera:camera-view:$cameraxVersion")
}
