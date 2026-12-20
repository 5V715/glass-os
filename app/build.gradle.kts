plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "dev.silas.arboosteroid"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.silas.arboosteroid"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    signingConfigs {
        // Committed debug keystore so every CI build has the same signature
        // and installs as an update instead of requiring an uninstall.
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    // "standard" has no notification-listener service, so Play Protect's
    // fraud protection does not block sideloading it. "notify" adds the
    // glasses notification overlay (needs adb install or Play Protect off).
    flavorDimensions += "features"
    productFlavors {
        create("standard") {
            dimension = "features"
            buildConfigField("boolean", "NOTIFICATIONS", "false")
        }
        create("notify") {
            dimension = "features"
            buildConfigField("boolean", "NOTIFICATIONS", "true")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    // FFmpeg audio decoders for Media3 (GPL-3.0), built by the Jellyfin project
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.5.0+1")
}
