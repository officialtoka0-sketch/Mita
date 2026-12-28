plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.jetbrains.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.mita.ai"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.mita.ai"
        minSdk = 33
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
        ndk { abiFilters += (project.findProperty("mita.abis") as String? ?: "arm64-v8a").split(",") }
    }

    buildTypes {
        debug { isMinifyEnabled = false }
        release { isMinifyEnabled = false }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin { jvmToolchain(17) }

    // Voice models are big binary files: keep them uncompressed (fast loading through AssetManager)
    androidResources {
        noCompress += listOf("onnx", "bin", "txt", "json", "glb", "fst")
    }
    packaging {
        jniLibs { useLegacyPackaging = true } // llama.cpp loads its CPU backends from nativeLibraryDir
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    }
}

dependencies {
    implementation(project(":lib"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity)
    implementation(libs.activity.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons)
    // Native/Java libraries kept in the repo (no JitPack / Maven lookups at build time)
    implementation(files("libs/filament-android-1.80.1.aar", "libs/gltfio-android-1.80.1.aar", "libs/piper-phonemize-1.6.1.aar"))
}

// Filament 1.80.1 AARs declare minCompileSdk 37 in their metadata although they use no API 37 (native libs);
// AGP 8.13 supports compileSdk 36 at most, so the metadata check is switched off.
tasks.matching { it.name.startsWith("check") && it.name.endsWith("AarMetadata") }.configureEach { enabled = false }
