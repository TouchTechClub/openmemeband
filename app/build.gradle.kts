plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "club.touchtech.openmemeband"
    // 37.1: Compose 1.13 needs the API 37 minor release to compile against. targetSdk stays 37.
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "club.touchtech.openmemeband"
        minSdk = 29
        targetSdk = 37
        // CI numbers nightly and stable builds alike by commit count, so either channel updates the other.
        versionCode = System.getenv("OMB_VERSION_CODE")?.toIntOrNull() ?: 63
        // Stable version in source. Nightly CI auto-bumps past the latest v* tag and appends "-alpha<n>".
        val baseVersionName = "0.1.0"
        versionName = System.getenv("OMB_VERSION_NAME")?.ifBlank { null } ?: baseVersionName
        // The channel a CI build is published on, "stable" or "nightly" (see .github/workflows). It is
        // the updater's starting channel; empty (local and pull-request builds) turns the updater off.
        val channel = System.getenv("OMB_UPDATE_CHANNEL").orEmpty().filter { it in 'a'..'z' }
        buildConfigField("String", "UPDATE_CHANNEL", "\"$channel\"")
    }

    signingConfigs {
        getByName("debug") {
            // A shared debug key here (gitignored) lets your debug builds update each other across
            // machines. Without it, debug builds use the machine's own default debug key.
            val shared = file("debug.keystore")
            if (shared.isFile) {
                storeFile = shared
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
        // The release key exists only as CI secrets (nightly builds in ci.yml, releases in release.yml).
        // Without it, release builds are unsigned.
        System.getenv("OMB_RELEASE_KEYSTORE")?.let { path ->
            create("release") {
                storeFile = file(path)
                storePassword = System.getenv("OMB_RELEASE_STORE_PASSWORD")
                keyAlias = System.getenv("OMB_RELEASE_KEY_ALIAS")
                keyPassword = System.getenv("OMB_RELEASE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            // R8 removes unused code and resources (proguard-rules.pro says why it does no more). Pull
            // requests only build debug, so a problem here first shows in a dev build or the nightly.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests {
            // Logging goes through android.util.Log, which does nothing in local unit tests.
            isReturnDefaultValues = true
            all { it.useJUnitPlatform() }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources {
        generateLocaleConfig = true
        // Only ship locales we actually translate so AndroidX/Compose AAR strings never leak half-translated UI.
        localeFilters += listOf("en", "pt-rBR", "es", "fr", "it", "pl", "de", "ru", "uk", "cs", "zh-rCN", "zh-rTW", "ja", "ko", "nl", "tr", "ro", "el", "in", "vi", "th", "hi")
    }

    sourceSets {
        // CI puts the signed band apps here (bandapps/omb-nav.rpk) before assembling; local builds
        // without them just don't offer the bundled install.
        getByName("main") {
            assets.directories.add("build/generated/bandapps")
        }
    }
}

androidComponents {
    // There are no instrumented tests; without this, Android lint still analyses an empty test variant.
    beforeVariants { it.androidTest.enable = false }
}

dependencies {
    implementation(project(":protocol"))

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.datastore.preferences)
    implementation(libs.core.ktx)
    implementation(libs.webkit)
    implementation(libs.health.connect)
    // Reads the password-protected Mi Fitness export (ZipCrypto or AES). Apache-2.0.
    implementation(libs.zip4j)
    implementation(libs.zxing.core)

    testImplementation(kotlin("test-junit5"))
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.kotlinx.coroutines.test)
}
