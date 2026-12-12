plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// The update check and self-update from the project's GitHub releases (ADR-0007). A build for
// Google Play is made with -Pmo.selfUpdate=false: then it has neither the code path nor the
// internet, install and notification permissions (src/selfUpdate/AndroidManifest.xml is left out).
val selfUpdate = providers.gradleProperty("mo.selfUpdate").map(String::toBooleanStrict).getOrElse(true)

android {
    namespace = "org.mobileofficefree.app"
    compileSdk = 37

    // The OCR model is read through AssetManager.openFd(), which only works on stored (uncompressed)
    // assets; storing it uncompressed also spares inflating 4.5 MB on first use.
    androidResources {
        noCompress += "traineddata"
    }

    defaultConfig {
        // Working id; it can still change before the first store release (docs/RAPOR-VE-PLAN.md §16).
        applicationId = "org.mobileofficefree.app"
        minSdk = 26
        targetSdk = 36
        // CI builds count up, so each test build installs over the previous one.
        val build = providers.environmentVariable("GITHUB_RUN_NUMBER").orNull?.toIntOrNull()
        versionCode = build ?: 1
        versionName = if (build != null) "0.1.0-dev.$build" else "0.1.0"
        buildConfigField("boolean", "SELF_UPDATE", selfUpdate.toString())
        // When this build's source was committed (epoch milliseconds; CI sets MO_BUILT_AT to HEAD's
        // commit time in seconds), 0 when unknown. The update sheet lists the change-log entries
        // newer than this as what an update brings (UpdateCore.changesSince).
        val builtAt = providers.environmentVariable("MO_BUILT_AT").orNull?.trim()?.toLongOrNull()?.takeIf { it > 0 } ?: 0L
        buildConfigField("long", "BUILT_AT", "${builtAt * 1000}L")
    }

    // The permissions, the job and the installer receiver of the self-update, merged into both
    // build types' manifests only when it is on.
    if (selfUpdate) {
        sourceSets.maybeCreate("debug").manifest.srcFile("src/selfUpdate/AndroidManifest.xml")
        sourceSets.maybeCreate("release").manifest.srcFile("src/selfUpdate/AndroidManifest.xml")
    }

    // One APK per processor family, plus a universal one: a phone needs only its own engine build
    // (the universal APK carries three and is about three times larger).
    splits {
        abi {
            // Play bundles split by ABI themselves; the explicit property also supports CI.
            val buildingBundle = gradle.startParameter.taskNames.any { it.contains("bundle", ignoreCase = true) }
            isEnable = providers.gradleProperty("mo.abiSplits").map(String::toBooleanStrict).getOrElse(!buildingBundle)
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    packaging {
        // JNA ships its loader for processors we build no engine for; leave them out.
        jniLibs.excludes += listOf("lib/armeabi/**", "lib/mips/**", "lib/mips64/**", "lib/x86/**")
    }

    signingConfigs {
        // A fixed debug key in the repository, so test builds from any machine update each other.
        // It signs nothing but debug builds; store releases use a private key kept out of the repo.
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        // Google Play's upload key: never in the repository. CI writes it from the repository's
        // secrets (docs/GOOGLE-PLAY.md); without them release builds use the debug key, for testing.
        val uploadStore = providers.environmentVariable("MO_UPLOAD_STORE_FILE").orNull
        if (uploadStore != null) {
            create("upload") {
                storeFile = file(uploadStore)
                storePassword = providers.environmentVariable("MO_UPLOAD_STORE_PASSWORD").get()
                keyAlias = providers.environmentVariable("MO_UPLOAD_KEY_ALIAS").get()
                keyPassword = providers.environmentVariable("MO_UPLOAD_KEY_PASSWORD").get()
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("upload") ?: signingConfigs.getByName("debug")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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
        // Keep .so files uncompressed and page-aligned so they load straight from the APK.
        jniLibs.useLegacyPackaging = false
    }
}

dependencies {
    implementation(project(":engine"))
    implementation(libs.tesseract)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    testImplementation(libs.junit)
}
