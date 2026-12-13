import java.net.URI

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The depth model is open source (Depth Anything V2, small, int8) and is fetched at
// build time so the repository stays small. If the download fails the build continues:
// the app then falls back to its built-in fast depth mode.
val depthModelFile = rootProject.layout.projectDirectory.file("app/src/main/assets/models/depth-anything-v2-small-q8.onnx")
val fetchDepthModel = tasks.register("fetchDepthModel") {
    description = "Downloads the on-device depth model into app/src/main/assets/models."
    val out = depthModelFile.asFile
    outputs.file(out)
    doLast {
        if (out.exists() && out.length() > 20_000_000L) return@doLast
        out.parentFile?.mkdirs()
        val url = "https://huggingface.co/onnx-community/depth-anything-v2-small/resolve/main/onnx/model_quantized.onnx"
        try {
            URI(url).toURL().openStream().use { input ->
                out.outputStream().use { output -> input.copyTo(output, 1 shl 16) }
            }
            logger.lifecycle("Depth model ready (${out.length()} bytes)")
        } catch (e: Exception) {
            logger.warn("Depth model download failed, the app will use fast depth mode: ${e.message}")
            out.delete()
        }
    }
}

tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(fetchDepthModel) }

android {
    namespace = "com.photo3d.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.photo3d.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
        resourceConfigurations += listOf("en")
    }

    // One APK per CPU type keeps the download small (the app ships a 27 MB model).
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = false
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
            // Signed with the standard debug key so the CI artifact installs on a phone.
            // Replace with your own keystore before publishing to a store.
            signingConfig = signingConfigs.getByName("debug")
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
        // The model is already compressed; do not deflate it again.
        noCompress += listOf("onnx")
    }

    packaging {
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
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")

    val composeBom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")

    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
