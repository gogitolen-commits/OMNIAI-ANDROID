plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val experimentalStudio = providers.gradleProperty("omniaiExperimentalStudio").orNull == "true"

android {
    namespace = "com.omniai.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.omniai.app"
        minSdk = 24
        targetSdk = 35
        versionCode = 28
        versionName = "4.0.0-preview.2"
        if (providers.gradleProperty("omniaiArm64Only").orNull == "true") {
            ndk.abiFilters.add("arm64-v8a")
        }
    }

    buildTypes.getByName("debug") {
        applicationIdSuffix = ".preview4b"
    }

    sourceSets.getByName("main") {
        java.srcDir(if (experimentalStudio) "src/experimentalStudio/java" else "src/standardStudio/java")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    // The offline ARM64 engine is an executable stored in Android's installed native library directory.
    packaging.jniLibs.useLegacyPackaging = true
}

dependencies {
    implementation("androidx.media3:media3-transformer:1.5.1")
    implementation("androidx.media3:media3-effect:1.5.1")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("com.alphacephei:vosk-android:0.3.75@aar")
    implementation("net.java.dev.jna:jna:5.18.1@aar")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:segmentation-selfie:16.0.0-beta6")
    if (experimentalStudio) implementation("com.google.mediapipe:tasks-vision-image-generator:0.10.26")
    implementation("com.google.mlkit:image-labeling:17.0.9")
    implementation("com.google.mlkit:language-id:17.0.6")
    implementation("com.google.mlkit:translate:17.0.3")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
