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
        versionCode = 23
        versionName = "0.9.2"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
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
    implementation("androidx.media3:media3-exoplayer:1.11.0")
    implementation("androidx.media3:media3-effect:1.11.0")
    implementation("androidx.media3:media3-ui:1.11.0")
    implementation("androidx.media3:media3-session:1.11.0")
    implementation("androidx.media3:media3-transformer:1.11.0")
    implementation("androidx.media3:lib-decoder-ffmpeg:1.11.0")
    implementation("androidx.media3:lib-decoder-opus:1.11.0")
    implementation("androidx.media3:lib-decoder-flac:1.11.0")
    implementation("androidx.media3:lib-decoder-iamf:1.11.0")
    implementation("androidx.media3:lib-decoder-mpegh:1.11.0")
    implementation("com.github.Ivorisnoob.smoothmotion-android:smoothmotion-media3:0.1.0")
    implementation("com.github.Ivorisnoob.smoothmotion-android:smoothmotion-ui:0.1.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
