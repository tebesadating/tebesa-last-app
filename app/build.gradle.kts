plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.sway"
    compileSdk = 34

    defaultConfig {
        // Tebesa's Android app id (fresh start on 2026-12-13: the old 1.0.x app was never distributed).
        applicationId = "com.tebesadating.app"
        minSdk = 26
        targetSdk = 34
        // GitHub's APK generator sets these from the build number, so every new APK installs over the last one.
        versionCode = (System.getenv("TEBESA_VERSION_CODE") ?: "5").toInt()
        versionName = System.getenv("TEBESA_VERSION_NAME") ?: "1.4"
    }

    // Release signing: the key is NOT in this repo. The GitHub workflow writes it from the repo secrets
    // TEBESA_KEYSTORE_B64 and TEBESA_KEYSTORE_PASSWORD. Without them only debug builds are possible.
    val keystoreFile = System.getenv("TEBESA_KEYSTORE")?.let { file(it) }
    signingConfigs {
        if (keystoreFile != null && keystoreFile.exists()) {
            create("tebesa") {
                storeFile = keystoreFile
                storePassword = System.getenv("TEBESA_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("TEBESA_KEY_ALIAS")?.takeIf { it.isNotEmpty() } ?: "tebesa"
                keyPassword = System.getenv("TEBESA_KEY_PASSWORD")?.takeIf { it.isNotEmpty() } ?: System.getenv("TEBESA_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfigs.findByName("tebesa")?.let { signingConfig = it }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.work:work-runtime-ktx:2.9.1")   // background check for phone notifications
    implementation("com.google.firebase:firebase-messaging:24.1.0")   // instant notifications (wakes the check above)
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.navigation:navigation-compose:2.8.2")
    implementation("io.coil-kt:coil-compose:2.7.0")   // real profile photos (live mode)
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
}
