import org.gradle.api.tasks.Exec

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Android 11. The shared Rust core needs renameat2, which the NDK exposes from this level.
val minimumSdk = 30
val rustAbis = listOf("arm64-v8a", "x86_64")
val rustLibraries = layout.buildDirectory.dir("rustJniLibs")

// Every merge to main publishes a GitHub release: this version when it is above
// the latest release, otherwise the latest release with the patch raised by one.
val appVersion = "0.1.2"

// The release workflow sets the version it picked (scripts/release-version.sh).
val releaseVersion = providers.environmentVariable("DENOTE_RELEASE_VERSION").orNull?.ifBlank { null }

// Only the emulator test sets these: a build with another version, updating from a local server.
val builtVersion = providers.environmentVariable("DENOTE_TEST_VERSION").orNull ?: releaseVersion ?: appVersion
val testUpdateServer = providers.environmentVariable("DENOTE_TEST_UPDATE_SERVER").orNull
val updateRepository = "denote-io/denote-android"

// The release key comes from the environment in CI, otherwise from ~/.signing, where
// scripts/create-signing-key.sh puts it. Without a key the release APK is unsigned.
val signingFolder = providers.environmentVariable("SIGNING_DIR")
    .orElse(providers.environmentVariable("HOME").map { "$it/.signing" })
    .map { File(it, "denote-android") }.orNull
val ciKeystore = providers.environmentVariable("DENOTE_KEYSTORE_FILE").orNull
val releaseKeystore = ciKeystore?.let { file(it) } ?: signingFolder?.resolve("release.p12")?.takeIf { it.exists() }

android {
    namespace = "dev.mbianchi.denote"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "dev.mbianchi.denote"
        minSdk = minimumSdk
        targetSdk = 37
        versionCode = builtVersion.split(".").fold(0) { code, part -> code * 1000 + part.toInt() }
        versionName = builtVersion
        buildConfigField(
            "String",
            "UPDATE_FEED",
            "\"${testUpdateServer?.plus("/latest.json") ?: "https://api.github.com/repos/$updateRepository/releases/latest"}\"",
        )
        buildConfigField(
            "String",
            "UPDATE_DOWNLOADS",
            "\"${testUpdateServer?.plus("/") ?: "https://github.com/$updateRepository/releases/download/"}\"",
        )
        // Spelled out so lint can see the x86_64 slice; keep in step with rustAbis.
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = if (ciKeystore != null) {
                    providers.environmentVariable("DENOTE_KEYSTORE_PASSWORD").get()
                } else {
                    releaseKeystore.resolveSibling("password").readText().trim()
                }
                keyAlias = "denote"
                keyPassword = storePassword
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        // View models log through android.util.Log, which JVM tests stub out.
        unitTests.isReturnDefaultValues = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    sourceSets["main"].jniLibs.directories.add(rustLibraries.get().asFile.path)
    if (testUpdateServer != null) sourceSets["main"].res.directories.add("src/updateTest/res")
}

// Builds the JNI bridge (bridge/, which wraps denote-core) for every packaged ABI.
val buildRustBridge = tasks.register<Exec>("buildRustBridge") {
    group = "build"
    description = "Cross-compiles the Rust bridge with cargo-ndk."
    val bridge = rootProject.layout.projectDirectory.dir("bridge")
    workingDir = bridge.asFile
    inputs.dir(bridge.dir("src"))
    inputs.files(bridge.file("Cargo.toml"), bridge.file("Cargo.lock"))
    outputs.dir(rustLibraries)
    val lockFile = bridge.file("Cargo.lock").asFile
    val verifier = libs.versions.rustlsVerifier.get()
    val ndk = androidComponents.sdkComponents.ndkDirectory
    doFirst {
        check("name = \"rustls-platform-verifier-android\"\nversion = \"$verifier\"" in lockFile.readText()) {
            "rustlsVerifier in gradle/libs.versions.toml must match rustls-platform-verifier-android in bridge/Cargo.lock"
        }
        environment("ANDROID_NDK_HOME", ndk.get().asFile.path)
    }
    commandLine(
        listOf("cargo", "ndk") +
            rustAbis.flatMap { listOf("-t", it) } +
            listOf(
                "-P", minimumSdk.toString(),
                "-o", rustLibraries.get().asFile.path,
                "build", "--release", "--locked",
            ),
    )
}

tasks.named("preBuild") { dependsOn(buildRustBridge) }

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.compose)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.zxing.core)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.markdown.renderer)
    implementation(libs.rustls.platform.verifier)
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
