import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// ./gradlew assembleRelease -PthehroCallsOnly builds Thehro without SMS reading or the notification listener.
val callsOnly = project.hasProperty("thehroCallsOnly")

android {
    sourceSets["main"].assets.srcDir(rootProject.file("models"))
    if (callsOnly) {
        sourceSets["debug"].manifest.srcFile("src/callsOnly/AndroidManifest.xml")
        sourceSets["release"].manifest.srcFile("src/callsOnly/AndroidManifest.xml")
    }
    namespace = "app.thehro"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.thehro"
        minSdk = 29
        targetSdk = 36
        // Matches the GitHub release tag v0.2.<run>; only release.yml sets THEHRO_RELEASE_RUN, other builds say "0.2-dev".
        val releaseRun = System.getenv("THEHRO_RELEASE_RUN")?.toIntOrNull()
        versionCode = 100 + (releaseRun ?: 0)
        versionName = (releaseRun?.let { "0.2.$it" } ?: "0.2-dev") + if (callsOnly) "-calls" else ""
        // This judge-facing APK currently supports ARM64 Android phones only.
        // 32-bit ARM and x86 emulator ABIs are not packaged.
        ndk {
            abiFilters += "arm64-v8a"
            // CI's emulator test (.github/workflows/emulator-e2e.yml) runs on x86_64; judges' APKs stay ARM64-only.
            if (project.hasProperty("thehroEmulator")) abiFilters += "x86_64"
        }
        // Only the emulator test build treats Android's Settings app as a UPI app, so CI can open one; judges' APKs get "".
        // Only the demo-capture branch build sets this, so the hold screens can be screen-recorded for the demo video; releases never do.
        // Calls-only build: no SMS permission and no notification listener in the manifest (src/callsOnly/AndroidManifest.xml).
        buildConfigField("boolean", "CALLS_ONLY", callsOnly.toString())
        buildConfigField("boolean", "DEMO_CAPTURE", (System.getenv("THEHRO_DEMO_CAPTURE") == "1").toString())
        buildConfigField("String", "TEST_UPI_PACKAGE", if (project.hasProperty("thehroEmulator")) "\"com.android.settings\"" else "\"\"")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    kotlin {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_21) }
    }

    buildFeatures { compose = true; buildConfig = true }

    // One permanent key (GitHub secret, decoded by CI) so a new release installs over the old one and keeps the user's data.
    val keystore = System.getenv("THEHRO_KEYSTORE")?.takeIf { it.isNotBlank() && file(it).exists() }
    signingConfigs {
        if (keystore != null) create("thehro") {
            storeFile = file(keystore)
            storePassword = System.getenv("THEHRO_KEYSTORE_PASSWORD")
            keyAlias = "thehro"
            keyPassword = System.getenv("THEHRO_KEYSTORE_PASSWORD")
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName(if (keystore != null) "thehro" else "debug")
            isMinifyEnabled = false
        }
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.08.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.10.0")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.datastore:datastore-preferences:1.1.7")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("com.google.mlkit:barcode-scanning:17.3.0")
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.18.0")
    testImplementation("junit:junit:4.13.2")
}
