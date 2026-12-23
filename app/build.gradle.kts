import java.security.KeyStore
import java.security.MessageDigest
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Release signing key, kept outside the repo: keystore.properties (git-ignored) in the project root with
// storeFile, storePassword, keyAlias, keyPassword. Without it, release builds are unsigned and debug builds use
// the local debug key (fine for a fork, but such an APK can't update the published app).
// With it, every build (debug too) is signed with the release key, so any APK installs over any other.
/** SHA-256 of the certificate every published Fossistant APK is signed with (v1.0.0 onward). */
val RELEASE_CERT_SHA256 = "40be3e29385a2cd5d4ed84ff91c151729b49d709ff1c9ca036c92addb102a227"

val releaseSigning = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

android {
    namespace = "org.fossistant.assistant"

    signingConfigs {
        if (releaseSigning.getProperty("storeFile") != null) {
            create("release") {
                storeFile = file(releaseSigning.getProperty("storeFile"))
                storePassword = releaseSigning.getProperty("storePassword")
                keyAlias = releaseSigning.getProperty("keyAlias")
                keyPassword = releaseSigning.getProperty("keyPassword")
            }
            // Android only updates an app with an APK signed by the same key. Refuse to build with any key but
            // the one the published releases use, so no build can lock a phone out of later updates.
            val keyStore = KeyStore.getInstance(KeyStore.getDefaultType())
            file(releaseSigning.getProperty("storeFile")).inputStream().use {
                keyStore.load(it, releaseSigning.getProperty("storePassword").toCharArray())
            }
            val certificate = keyStore.getCertificate(releaseSigning.getProperty("keyAlias"))
                ?: throw GradleException("keystore.properties: no key named '${releaseSigning.getProperty("keyAlias")}' in the keystore")
            val digest = MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
                .joinToString("") { "%02x".format(it) }
            if (digest != RELEASE_CERT_SHA256) {
                throw GradleException("keystore.properties points to a key with certificate $digest, not the release key $RELEASE_CERT_SHA256")
            }
        }
    }
    compileSdk = 35

    defaultConfig {
        applicationId = "org.fossistant.assistant"
        minSdk = 29 // Android 10+ for modern VoiceInteractionService, MediaCodec, & 64-bit mmap
        targetSdk = 35
        versionCode = 3
        versionName = "1.2.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Where the app downloads its language models: Gemma 4 E2B (slim only; full bundles it) and LFM3-VL.
        // Always a fixed revision, because files on `main` get replaced. Override with -PgemmaModelUrl=... or
        // -Plfm3ModelUrl=...; downloads are still checked against the size and SHA-256 in PrimaryLlmModel.
        val gemmaUrl = (project.findProperty("gemmaModelUrl") as String?)
            ?: "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/ee5aff3ceb300961612fa38b314dd4ff8dfabea0/gemma-4-E2B-it.litertlm"
        buildConfigField("String", "GEMMA_MODEL_URL", "\"$gemmaUrl\"")
        val lfm3Url = (project.findProperty("lfm3ModelUrl") as String?)
            ?: "https://huggingface.co/Kavic/LFM3-VL-2B-litertlm/resolve/ad838a8cd776d597dfb07ffb4b94d2658447b0f8/LFM3-VL-2B_int4_32k.litertlm"
        buildConfigField("String", "LFM3_MODEL_URL", "\"$lfm3Url\"")

        ndk {
            // Package arm64-v8a only so x86_64 devices don't select an incomplete ABI missing whisper/sd libs
            abiFilters += listOf("arm64-v8a")
        }
    }

    // APKs with the same applicationId and signing key, so any one installs over another and keeps the data:
    // - full: Gemma 4 E2B (with its MTP drafter) and Whisper Small (app/src/full + app/src/voice assets).
    // - slim: code only (~140 MB). Installed over full, it only replaces the code.
    // On first launch the full APK unpacks its models into private storage, where they survive later
    // installs: install full once, then update with slim.
    flavorDimensions += "models"
    productFlavors {
        create("full") {
            dimension = "models"
            isDefault = true
            buildConfigField("boolean", "BUNDLES_MODELS", "true")
        }
        create("slim") {
            dimension = "models"
            versionNameSuffix = "-slim"
            buildConfigField("boolean", "BUNDLES_MODELS", "false")
        }
    }
    // Whisper (voice) ships in the model APK.
    sourceSets {
        getByName("full").assets.srcDir("src/voice/assets")
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            // A debug build signed with the debug key would block every later release update on that phone.
            signingConfigs.findByName("release")?.let { signingConfig = it }
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf(
            "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi",
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
            "-Xskip-metadata-version-check"
        )
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources {
        // Keep neural network weight files uncompressed in APK/AAB for zero-copy mmap & fast streaming
        noCompress += listOf("litertlm", "onnx", "model", "tflite", "bin", "gguf")
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    lint {
        // Lifecycle 2.10's LiveData check crashes this Android Gradle Plugin's lint. The app has no LiveData.
        disable += "NullSafeMutableLiveData"
    }
}

// The bundled models push the model APKs past 2 GB, which overflows AGP's incremental (in-place) APK update
// ("integer overflow" in packageFullDebug). Wiping the previous APK in a separate task before packaging makes
// Gradle see missing outputs and repackage from scratch instead.
listOf("Full").forEach { flavor ->
    listOf("Debug", "Release").forEach { buildType ->
        val wipe = tasks.register<Delete>("wipe$flavor${buildType}ApkBeforePackaging") {
            delete(
                layout.buildDirectory.dir("outputs/apk/${flavor.replaceFirstChar { it.lowercase() }}/${buildType.lowercase()}"),
                layout.buildDirectory.dir("intermediates/incremental/package$flavor$buildType")
            )
        }
        tasks.configureEach {
            if (name == "package$flavor$buildType") dependsOn(wipe)
        }
    }
}

// LiteRT-LM 0.21.0's classes need Java 25 to run, so the unit tests use it; the build itself stays on 21. Android
// Studio ships one (its jbr folder): point org.gradle.java.installations.paths at it if Gradle doesn't find any.
tasks.withType<Test>().configureEach {
    javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(25)) })
}

dependencies {
    // Google LiteRT-LM 0.21.0 (on-device runtime for Gemma 4 E2B and LFM3-VL)
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.21.0")

    // Core Android & Coroutines
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("org.jetbrains.kotlin:kotlin-reflect:2.1.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")

    // Jetpack Compose Material 3
    val composeBom = platform("androidx.compose:compose-bom:2024.11.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // OkHttp & Jsoup for lightweight zero-API-key local Web Search & Page Extraction tools
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jsoup:jsoup:1.18.1")

    // Unit Testing
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}
