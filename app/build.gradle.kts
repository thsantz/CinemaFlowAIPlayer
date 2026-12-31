
import java.net.URL
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// DVD-enabled libmpv (mpv + libdvdnav + libdvdread), pinned to PEK-TV's
// published AAR. Verify the Git blob SHA-1 before allowing it into the build.
val dvdMpvAar = layout.buildDirectory.file("generated/dvd-mpv/libmpv-custom.aar")
val downloadDvdMpvAar by tasks.registering {
    // The native workflow must create the custom AAR before Gradle starts.
    // This task deliberately has no declared outputs: it always verifies the
    // exact file and checksum instead of accepting a stale/up-to-date artifact.
    doLast {
        val target = dvdMpvAar.get().asFile
        val checksum = target.resolveSibling(target.name + ".sha256")
        check(target.isFile) {
            "Custom DVD MPV AAR is missing: $target. Refusing the legacy MPV 0.41 fallback."
        }
        check(checksum.isFile) {
            "Custom DVD MPV AAR checksum is missing: $checksum"
        }
        val actual = MessageDigest.getInstance("SHA-256").digest(target.readBytes())
            .joinToString("") { "%02x".format(it) }
        val expected = checksum.readText().trim()
        check(actual == expected) {
            "Custom DVD MPV AAR SHA-256 mismatch: expected=$expected actual=$actual"
        }
        logger.lifecycle("Verified custom DVD MPV AAR: $actual ($target)")
    }
}

android {
    namespace = "br.com.thsantz.cinemaflow"
    compileSdk = 36
    defaultConfig {
        applicationId = "br.com.thsantz.cinemaflow"
        minSdk = 29
        targetSdk = 35
        versionCode = 41
        versionName = "0.11.2"
        ndk { abiFilters += listOf("arm64-v8a") }
    }
    packaging {
        jniLibs { pickFirsts += "**/libc++_shared.so" }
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
    implementation(files(dvdMpvAar).builtBy(downloadDvdMpvAar))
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
    debugImplementation("androidx.compose.ui:ui-tooling")
}

// Download and verify the native DVD player before Android resolves the local AAR.
tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(downloadDvdMpvAar) }
