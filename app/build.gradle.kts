plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "app.pdfreader"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.mindpage"
        minSdk = 26
        targetSdk = 36
        versionCode = 105
        versionName = "0.1.105"
        // Phones only: drops the x86 native libraries (emulators) and makes the APK noticeably smaller.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }
    // Release signing secrets come from the environment (CI secrets / local shell),
    // never from the repository: keystores are git-ignored and no password is
    // hard-coded. Without them, release builds fall back to the debug key so CI
    // still produces an installable APK for testing; that APK is NOT for Google
    // Play. For Play, provide KEYSTORE_FILE, KEYSTORE_PASSWORD, KEY_ALIAS and
    // KEY_PASSWORD and build an AAB (./gradlew bundleRelease).
    val releaseKeystoreFile = System.getenv("KEYSTORE_FILE")?.let { file(it) }?.takeIf { it.exists() }
        ?: file("release.keystore").takeIf { it.exists() }
    val hasReleaseSigning = releaseKeystoreFile != null &&
        !System.getenv("KEYSTORE_PASSWORD").isNullOrBlank() &&
        !System.getenv("KEY_ALIAS").isNullOrBlank() &&
        !System.getenv("KEY_PASSWORD").isNullOrBlank()
    signingConfigs {
        create("release") {
            if (hasReleaseSigning) {
                storeFile = releaseKeystoreFile
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
            enableV4Signing = true
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            isDebuggable = false
            isJniDebuggable = false
            signingConfig = signingConfigs.getByName(if (hasReleaseSigning) "release" else "debug")
        }
        debug {
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
    buildFeatures { compose = true }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.08.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.1")
    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.room:room-ktx:2.7.2")
    // PDFium: text positions for sentence highlighting (accessed by reflection in tts/PdfiumTextEngine.kt)
    implementation("io.legere:pdfiumandroid:1.0.35")
    ksp("androidx.room:room-compiler:2.7.2")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // On-device OCR for scanned PDFs (no API cost)
    implementation("com.google.mlkit:text-recognition:16.0.1")
    // Offline Persian OCR (ML Kit does not support Arabic-script Persian).
    // Tesseract4Android (Tesseract 5, reads the bundled LSTM fas model). JitPack's artifacts for it are flaky,
    // so CI downloads the AAR once (with retries + cache) into app/libs; see .github/workflows/build-apk.yml.
    // Bundled offline AAR (Tesseract4Android 4.8.0 from JitPack). Required for Persian OCR without network.
    implementation(files("libs/tesseract4android.aar"))
    implementation("androidx.annotation:annotation:1.9.1")
    testImplementation("junit:junit:4.13.2")

}
