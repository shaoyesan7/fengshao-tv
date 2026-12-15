import java.io.BufferedReader
import java.util.Base64

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.lizongying.mytv0"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.lizongying.mytv0"
        minSdk = 21
        targetSdk = 35
        versionCode = getVersionCode()
        versionName = getVersionName()
    }

    buildFeatures {
        viewBinding = true
    }

    // Fixed signing key (personal project): keystore ships base64-encoded
    // in the repo so every CI build has the SAME signature and installs
    // as an upgrade, keeping user config. Trade-off: anyone can sign
    // with this key; acceptable for a personal open-source debug build.
    signingConfigs {
        create("fengshao") {
            val b64 = file("fengshao.keystore.b64")
            val ks = file("fengshao.keystore")
            if (b64.exists() && !ks.exists()) {
                ks.writeBytes(Base64.getMimeDecoder().decode(b64.readText()))
            }
            storeFile = ks
            storePassword = "fengshaotv"
            keyAlias = "fengshao"
            keyPassword = "fengshaotv"
        }
    }

    // ABI splits: arm64 (K60) + armv7 (N1) + universal fallback.
    // Same package/signing/versionCode across splits and build types,
    // so a slim split installs over the debug universal (and back)
    // keeping config; wrong-ABI package simply refuses to install.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = true
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("fengshao")
        }
        release {
            signingConfig = signingConfigs.getByName("fengshao")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        // Flag to enable support for the new language APIs
        // For AGP 4.1+
        isCoreLibraryDesugaringEnabled = true

        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions {
        jvmTarget = "1.8"
    }
}

fun getTag(): String {
    return try {
        val process = Runtime.getRuntime().exec("git describe --tags --always")
        process.waitFor()
        process.inputStream.bufferedReader().use(BufferedReader::readText).trim().removePrefix("v")
    } catch (_: Exception) {
        ""
    }
}

fun getVersionCode(): Int {
    // CI: monotonically increasing via GitHub run number so every build
    // installs as an upgrade over the previous one.
    System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()?.let { return 1000 + it }
    return try {
        val arr = (getTag().replace(".", " ").replace("-", " ") + " 0").split(" ")
        arr[0].toInt() * 16777216 + arr[1].toInt() * 65536 + arr[2].toInt() * 256 + arr[3].toInt()
    } catch (_: Exception) {
        1
    }
}

fun getVersionName(): String {
    return getTag().ifEmpty {
        "0.0.0-1"
    }
}

dependencies {
    // For AGP 7.4+
    coreLibraryDesugaring(libs.desugar.jdk.libs)

    implementation(libs.media3.ui)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.exoplayer.dash)
    implementation(libs.media3.exoplayer.rtsp)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.media3.datasource.rtmp)

    implementation(libs.nanohttpd)
    implementation(libs.gua64)
    implementation(libs.zxing)
    implementation(libs.glide)

    implementation(libs.gson)
    implementation(libs.okhttp)

    implementation(libs.core.ktx)
    implementation(libs.coroutines)

    implementation(libs.constraintlayout)
    implementation(libs.appcompat)
    implementation(libs.recyclerview)
    implementation(libs.lifecycle.viewmodel)

    implementation(files("libs/lib-decoder-ffmpeg-release.aar"))

    testImplementation("junit:junit:4.13.2")
}

// Gate: no APK unless unit tests pass (CI runs assembleDebug only,
// so bind the test task here instead of editing the workflow).
// Slim coexistence: release type has R8 + resource shrinking, ABI
// splits are on, and signing/package/versionCode match debug, so the
// slim arm64/armv7 release packages install over the debug universal
// (and back) keeping config. CI only runs assembleDebug and uploads
// the debug output dir, so copy the slim release APKs in there with
// a slim- prefix; debug universal remains the fallback package.
val copySlimApks = tasks.register<Copy>("copySlimApks") {
    dependsOn("assembleRelease")
    mustRunAfter("assembleDebug")
    from(layout.buildDirectory.dir("outputs/apk/release"))
    into(layout.buildDirectory.dir("outputs/apk/debug"))
    include("*.apk")
    rename { "slim-$it" }
}

// NOTE: coupling copySlimApks as assembleDebug finalizer failed CI
// run32 after the compile fix (release/R8 stage, logs not readable
// unauthenticated). Decoupled so debug delivery is never blocked by
// the slim build; run copySlimApks separately once release is fixed.
tasks.configureEach {
    if (name == "assembleDebug") {
        dependsOn("testDebugUnitTest")
    }
}