plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "br.com.thsantz.cinemaflow"
    compileSdk = 36
    defaultConfig {
        applicationId = "br.com.thsantz.cinemaflow"
        minSdk = 29
        targetSdk = 35
        versionCode = 32
        versionName = "0.10.1"
        ndk { abiFilters += listOf("arm64-v8a") }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.02.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("io.put:media3-ffmpeg-decoder:1.11.1+2")
    // LibVLC software-decoding fallback for MPEG-2 Program Stream, VOB and DVD ISO.
    implementation("org.videolan.android:libvlc-all:3.7.8")
    implementation("androidx.media3:media3-effect:1.11.1")
    implementation("androidx.media3:media3-ui:1.11.1")
    implementation("androidx.media3:media3-session:1.11.1")
    implementation("androidx.media3:media3-transformer:1.11.1")
    implementation("io.github.yuroyami:archivekodec-iso-android:1.0.0-beta01")
    implementation("com.github.Ivorisnoob.smoothmotion-android:smoothmotion-media3:0.1.0")
    implementation("com.github.Ivorisnoob.smoothmotion-android:smoothmotion-ui:0.1.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
