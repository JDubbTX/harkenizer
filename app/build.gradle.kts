import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) {
        f.inputStream().use { load(it) }
    }
}

fun localPropString(key: String): String {
    return localProps.getProperty(key, "")
        .trim()
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
}

fun resolveBaseVersionName(): String {
    return try {
        val process = ProcessBuilder("git", "describe", "--tags", "--abbrev=0", "--match", "v[0-9]*.[0-9]*.[0-9]*")
            .directory(rootProject.projectDir)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText().trim()
        if (process.waitFor() == 0 && output.startsWith("v") && output.length > 1) {
            output.removePrefix("v")
        } else {
            "1.0.0"
        }
    } catch (_: Exception) {
        "1.0.0"
    }
}

fun resolveAutoBuildNumber(): Int {
    val counterFile = rootProject.file(".gradle/build-number.txt")
    val current = counterFile.takeIf { it.exists() }
        ?.let { runCatching { it.readText().trim().toInt() }.getOrNull() }
        ?.coerceAtLeast(1)
        ?: 1
    val isPackagingBuild = gradle.startParameter.taskNames.any { task ->
        val lower = task.lowercase()
        lower.contains("assemble") || lower.contains("bundle") || lower.contains("install")
    }
    return if (isPackagingBuild) {
        val next = current + 1
        counterFile.parentFile?.mkdirs()
        counterFile.writeText(next.toString())
        next
    } else {
        current
    }
}

android {
    namespace = "com.harkenizer.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.harkenizer.app"
        minSdk = 26
        targetSdk = 36
        val releaseVersionName = (project.findProperty("versionName") as String?)
            ?.takeIf { it.isNotBlank() } ?: resolveBaseVersionName()
        val releaseVersionCode = (project.findProperty("versionCode") as String?)
            ?.toIntOrNull() ?: resolveAutoBuildNumber()
        versionCode = releaseVersionCode
        versionName = releaseVersionName

        buildConfigField("String", "DEFAULT_M365_CLIENT_ID", "\"${localPropString("harkenizer.m365.clientId")}\"")
        buildConfigField("String", "DEFAULT_GOOGLE_CLIENT_ID", "\"${localPropString("harkenizer.google.clientId")}\"")
        buildConfigField("String", "DEFAULT_GOOGLE_CLIENT_SECRET", "\"${localPropString("harkenizer.google.clientSecret")}\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    val keystoreFile = System.getenv("RELEASE_KEYSTORE_PATH")
        ?.takeIf { it.isNotBlank() }
        ?.let(::file)
        ?.takeIf { it.exists() }

    signingConfigs {
        if (keystoreFile != null) {
            create("release") {
                storeFile = keystoreFile
                storePassword = System.getenv("RELEASE_KEYSTORE_PASSWORD") ?: ""
                keyAlias = System.getenv("RELEASE_KEY_ALIAS") ?: ""
                keyPassword = System.getenv("RELEASE_KEY_PASSWORD") ?: ""
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (keystoreFile != null) {
                signingConfig = signingConfigs.getByName("release")
            }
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
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    // On-device STT: Sherpa-ONNX 2.0.3 AAR
    implementation(files("libs/sherpa-onnx-2.0.3.aar"))

    // On-device Gemini Nano Prompt API & Speech Recognition API via AICore
    implementation("com.google.mlkit:genai-prompt:1.0.0-beta5")
    implementation("com.google.mlkit:genai-speech-recognition:1.0.0-alpha2")

    // Pure-Java Opus decoder for Omi BLE audio packets (zero NDK conflicts)
    implementation("io.github.jaredmdobson:concentus:1.0.1")

    // Archive extraction for on-device Sherpa-ONNX .tar.bz2 model downloads
    implementation("org.apache.commons:commons-compress:1.27.1")

    // Networking: OkHttp (REST + Gemini Live WebSocket)
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Jetpack Compose BOM
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // AndroidX Core, Lifecycle, Activity
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.media:media:1.7.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    // Room SQLite Database for transcripts & Gemini summaries
    val roomVersion = "2.8.5"
    implementation("androidx.room:room-runtime:$roomVersion")
    implementation("androidx.room:room-ktx:$roomVersion")
    ksp("androidx.room:room-compiler:$roomVersion")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Unit testing
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
