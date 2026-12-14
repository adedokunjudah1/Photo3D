import java.net.URI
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
        versionCode = appVersionCode
        versionName = appVersionName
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
    implementation("androidx.core:core-splashscreen:1.0.1")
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
