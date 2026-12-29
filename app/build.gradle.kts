
import java.net.URL
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// DVD-enabled libmpv (mpv + libdvdnav + libdvdread), pinned to PEK-TV's
// published AAR. Verify the Git blob SHA-1 before allowing it into the build.
val dvdMpvAar = layout.buildDirectory.file("third-party/libmpv-release.aar")
val downloadDvdMpvAar by tasks.registering {
    // The native CI step creates this AAR and its checksum immediately before Gradle.
    // Never restore this generated binary from Gradle build cache: the checksum sidecar
    // is part of the same artifact and must always describe the exact AAR on disk.
    outputs.cacheIf { false }
    outputs.files(dvdMpvAar, dvdMpvAar.map { it.asFile.resolveSibling("libmpv-release.aar.sha256") })
    doLast {
        val target = dvdMpvAar.get().asFile
        if (!target.exists()) {
            target.parentFile.mkdirs()
            val source = URL("https://raw.githubusercontent.com/Pek-Industries/PEK-TV/0e668c18cd4f52910aa232086e7c075a30fb5b4f/android/app/libs/libmpv-release.aar")
            val connection = source.openConnection().apply {
                connectTimeout = 30_000
                readTimeout = 180_000
            }
            connection.getInputStream().use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
        }
        val bytes = target.readBytes()
        val customSha = target.resolveSibling("libmpv-release.aar.sha256")
        val algorithm = if (customSha.isFile) "SHA-256" else "SHA-1"
        val payload = if (algorithm == "SHA-1") {
            "blob ${bytes.size}\u0000".toByteArray(Charsets.UTF_8) + bytes
        } else bytes
        val actual = MessageDigest.getInstance(algorithm).digest(payload)
            .joinToString("") { "%02x".format(it) }
        val expected = if (customSha.isFile) customSha.readText().trim()
            else "5f7188cbbe87f0819e5087c8c935315734f8134c"
        check(actual == expected) {
            "DVD libmpv AAR checksum mismatch: expected=$expected actual=$actual"
        }
    }
}

android {
    namespace = "br.com.thsantz.cinemaflow"
    compileSdk = 36
    defaultConfig {
        applicationId = "br.com.thsantz.cinemaflow"
        minSdk = 29
        targetSdk = 35
        versionCode = 40
        versionName = "0.11.1"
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
