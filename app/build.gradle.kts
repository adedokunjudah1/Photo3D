import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Version numbers live in gradle.properties, so a release is one edit.
val appVersionCode = (providers.gradleProperty("VERSION_CODE").orNull ?: "1").toIntOrNull() ?: 1
val appVersionName = providers.gradleProperty("VERSION_NAME").orNull ?: "1.0"

// Release signing: keystore.properties (local) or PHOTO3D_* environment variables (CI).
// The keystore file and its passwords are never committed.
val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

fun signingValue(property: String, env: String): String? =
    System.getenv(env)?.takeIf { it.isNotBlank() }
        ?: keystoreProperties.getProperty(property)?.takeIf { it.isNotBlank() }

val releaseStorePassword = signingValue("storePassword", "PHOTO3D_KEYSTORE_PASSWORD")
val releaseKeyAlias = signingValue("keyAlias", "PHOTO3D_KEY_ALIAS")
val releaseKeyPassword = signingValue("keyPassword", "PHOTO3D_KEY_PASSWORD") ?: releaseStorePassword
val releaseKeyFile = signingValue("storeFile", "PHOTO3D_KEYSTORE")
    ?.let { rootProject.file(it) }
    ?.takeIf { it.exists() && !releaseStorePassword.isNullOrBlank() && !releaseKeyAlias.isNullOrBlank() }

android {
    namespace = "com.photo3d.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.photo3d.app"
        minSdk = 26
        targetSdk = 34
        versionCode = appVersionCode
        versionName = appVersionName
        resourceConfigurations += listOf("en")
    }

    // One APK per CPU type keeps the download small.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = false
        }
    }

    signingConfigs {
        if (releaseKeyFile != null) {
            create("release") {
                storeFile = releaseKeyFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Use the real release key when keystore.properties or the PHOTO3D_* secrets exist.
            // Without a key the APK is signed with the debug key so it still installs.
            signingConfig = if (releaseKeyFile != null) {
                logger.lifecycle("Release signing: own key (${releaseKeyFile.name})")
                signingConfigs.getByName("release")
            } else {
                logger.warn("Release signing: debug key. Add keystore.properties or the PHOTO3D_* secrets.")
                signingConfigs.getByName("debug")
            }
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
    }

    androidResources {
        // The ONNX file stays uncompressed so ONNX Runtime can map it without a copy.
        noCompress += listOf("onnx")
    }

    packaging {
        jniLibs {
            // OpenCV and ONNX Runtime both ship C++ runtime parts. Keep one copy.
            pickFirsts += listOf("lib/**/libc++_shared.so")
        }
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/DEPENDENCIES",
                "DebugProbesKt.bin",
                "kotlin-tooling-metadata.json"
            )
        }
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    val composeBom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")

    // CameraX: 40-photo capture screen.
    val cameraX = "1.3.4"
    implementation("androidx.camera:camera-core:$cameraX")
    implementation("androidx.camera:camera-camera2:$cameraX")
    implementation("androidx.camera:camera-lifecycle:$cameraX")
    implementation("androidx.camera:camera-view:$cameraX")

    // OpenCV: ORB features, matching, math for photogrammetry (no AI model).
    implementation("org.opencv:opencv:4.10.0")

    // ONNX Runtime Mobile: runs the small Shap-E INT8 model for 1-photo ideas.
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.19.2")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
