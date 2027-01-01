plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val libV2rayAar = file("libs/libv2ray.aar")
val hevTunnelAar = file("libs/hev-socks5-tunnel.aar")

val verifyNativeLibraries by tasks.registering {
    group = "verification"
    description = "Fails the build if required native Xray-core or tun2socks AAR files are missing."
    doLast {
        val missing = mutableListOf<String>()
        if (!libV2rayAar.exists() || libV2rayAar.length() == 0L) {
            missing.add(
                "app/libs/libv2ray.aar (AndroidLibXrayLite from https://github.com/2dust/AndroidLibXrayLite/releases)"
            )
        }
        if (!hevTunnelAar.exists() || hevTunnelAar.length() == 0L) {
            missing.add(
                "app/libs/hev-socks5-tunnel.aar (tun2socks from https://github.com/heiher/hev-socks5-tunnel/releases)"
            )
        }
        if (missing.isNotEmpty()) {
            throw GradleException(
                buildString {
                    appendLine("================================================================")
                    appendLine("Nod build failed: required native VPN library AAR(s) are missing.")
                    appendLine("No fake/stub connectivity is permitted in this project.")
                    appendLine()
                    missing.forEach { appendLine("  - $it") }
                    appendLine()
                    appendLine("To build the APK:")
                    appendLine("  1. Run the GitHub Actions workflow: .github/workflows/build-apk.yml")
                    appendLine("  2. Or manually download both official release AARs into app/libs/")
                    appendLine("     and re-run Gradle.")
                    appendLine("================================================================")
                }
            )
        }
    }
}

android {
    namespace = "com.nod.vpn"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.aistudio.nod.vxqktm"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    signingConfigs {
        create("debugConfig") {
            storeFile = file("${rootDir}/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debugConfig")
            isMinifyEnabled = false
        }
        release {
            signingConfig = signingConfigs.getByName("debugConfig")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "META-INF/DEPENDENCIES"
            )
        }
    }
}

tasks.named("preBuild") {
    dependsOn(verifyNativeLibraries)
}

dependencies {
    implementation(files("libs/libv2ray.aar"))
    implementation(files("libs/hev-socks5-tunnel.aar"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.navigation.compose)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.zxing.core)
    implementation(libs.androidx.work.runtime.ktx)

    testImplementation(libs.junit)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
