plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Google only gives its Home SDK to signed-in developers, so it can't come with the project. Nook builds without it,
// just with no smart home. See the README for how to add it.
val homeSdk = "17.12.0"
val hasHomeSdk = File(System.getProperty("user.home"), ".m2/repository/com/google/android/gms/play-services-home/$homeSdk").exists()

android {
    sourceSets["main"].kotlin.directories += if (hasHomeSdk) "src/google/java" else "src/noGoogle/java"
    namespace = "app.nook"
    compileSdk { version = release(36) { minorApiLevel = 1 } }
    buildToolsVersion = "36.1.0"

    defaultConfig {
        applicationId = "app.nook"
        minSdk = 28
        // The Echo Show 8 ROM is Android 11 (API 30), so target exactly what we run on.
        targetSdk = 30
        versionCode = 15
        versionName = "0.6.8"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a") }
    }
    buildTypes {
        // Much smoother than debug on the Echo's slow processor. Signed with your local debug key so it can
        // be sideloaded; switch to a real key before publishing builds for other people.
        release { signingConfig = signingConfigs.getByName("debug") }
    }
    // Already compressed or memory-mapped; compressing them again only slows loading.
    androidResources { noCompress += "onnx" }
    // C and C++ interfaces to the speech library, which we call from Kotlin.
    packaging { jniLibs.excludes += listOf("**/libsherpa-onnx-c-api.so", "**/libsherpa-onnx-cxx-api.so") }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Sideloaded onto one fixed device, so the Play Store target-API rule does not apply.
    lint { disable += "ExpiredTargetSdkVersion" }
}

val checkSpeechModel by tasks.registering {
    val needed = files("src/main/assets/model-en-gb/uuid", "src/main/assets/dictation/encoder.onnx", "src/main/assets/voices/northern.onnx")
    doLast {
        if (needed.any { !it.exists() }) throw GradleException("Speech models missing. Run: scripts/fetch-models.sh")
    }
}
tasks.named("preBuild") { dependsOn(checkSpeechModel) }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.12.00"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    // The web app's live connection.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    if (hasHomeSdk) {
        implementation("com.google.android.gms:play-services-home:$homeSdk")
        implementation("com.google.android.gms:play-services-home-types:$homeSdk")
        implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.11.0")
    }
    // Plays the radio. Android's own player stalls on some stations and can't tell us what's on.
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.11.1")
    // Live video from cameras.
    implementation("io.github.webrtc-sdk:android:150.7871.10")
    implementation(files("libs/sherpa-onnx-1.13.8.aar"))
    implementation("com.alphacephei:vosk-android:0.3.75@aar")
    implementation("net.java.dev.jna:jna:5.18.1@aar")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
}
