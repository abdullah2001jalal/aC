plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.proscanner.doclens"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.proscanner.doclens"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0.0"

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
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

    // Prevent compression of ONNX and TFLite models for fast memory-mapped loading
    androidResources {
        noCompress += listOf("ort", "tflite")
    }

    // Resolve duplicate native libraries shared between OpenCV, ONNX Runtime, and CameraX
    packaging {
        jniLibs {
            pickFirsts += setOf(
                "**/libc++_shared.so",
                "**/libimage_processing_util_jni.so"
            )
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")

    // CameraX for real-time camera preview, analysis, and high-res capture
    val cameraxVersion = "1.3.4"
    implementation("androidx.camera:camera-core:$cameraxVersion")
    implementation("androidx.camera:camera-camera2:$cameraxVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraxVersion")
    implementation("androidx.camera:camera-view:$cameraxVersion")

    // ONNX Runtime Android for mnv2_ep42_wb_quant.ort and triclass_doc_classifier.ort
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.19.2")

    // TensorFlow Lite for clf_model.tflite
    implementation("org.tensorflow:tensorflow-lite:2.16.1")

    // Official OpenCV Android SDK from Maven Central
    implementation("org.opencv:opencv:4.10.0")
}
