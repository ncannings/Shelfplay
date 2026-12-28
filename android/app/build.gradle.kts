import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Deployer values live in android/secrets.properties (gitignored; template: secrets.example.properties).
// Every value may be blank: the app builds and runs, with family sync and Spotify disabled.
val secrets = Properties().apply {
    val f = rootProject.file("secrets.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun secret(name: String) = (secrets.getProperty(name) ?: System.getenv(name) ?: "").trim()

android {
    namespace = "stream.shelfplay.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "stream.shelfplay.app"
        minSdk = 26
        targetSdk = 36
        versionCode = (secret("SHELFPLAY_VERSION_CODE").ifEmpty { "1" }).toInt()
        versionName = "1.0"
        buildConfigField("String", "API_HOST", "\"${secret("SHELFPLAY_API_HOST")}\"")
        buildConfigField("String", "SPOTIFY_CLIENT_ID", "\"${secret("SPOTIFY_CLIENT_ID")}\"")
    }

    signingConfigs {
        create("upload") {
            val store = secret("SHELFPLAY_UPLOAD_STORE")
            if (store.isNotEmpty()) {
                storeFile = file(store)
                storePassword = secret("SHELFPLAY_UPLOAD_STORE_PASSWORD")
                keyAlias = secret("SHELFPLAY_UPLOAD_KEY_ALIAS")
                keyPassword = secret("SHELFPLAY_UPLOAD_KEY_PASSWORD").ifEmpty { secret("SHELFPLAY_UPLOAD_STORE_PASSWORD") }
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (secret("SHELFPLAY_UPLOAD_STORE").isNotEmpty()) signingConfig = signingConfigs.getByName("upload")
        }
        // Optimised like release but signed with the local debug key: for testing on emulators and phones.
        // Never uploaded (Play rejects debug-signed builds).
        create("staging") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".staging"
            matchingFallbacks += "release"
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
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.08.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.2")
    implementation("androidx.core:core-ktx:1.16.0")

    val camerax = "1.4.2"
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
    implementation("com.google.mlkit:barcode-scanning:17.3.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("androidx.exifinterface:exifinterface:1.4.1")

    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.10.2")

    testImplementation("junit:junit:4.13.2")
}
