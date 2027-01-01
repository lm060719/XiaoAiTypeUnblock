plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val releaseKeystorePath = providers.environmentVariable("ANDROID_KEYSTORE_PATH").orNull
val requireReleaseSigning = providers.environmentVariable("REQUIRE_RELEASE_SIGNING").orNull == "true"
check(!requireReleaseSigning || !releaseKeystorePath.isNullOrBlank()) {
    "Release signing requires ANDROID_KEYSTORE_PATH."
}

android {
    namespace = "io.mo.xatype"
    buildToolsVersion = "37.0.0"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        applicationId = "io.mo.xatype"
        minSdk = 26
        targetSdk = 34
        versionCode = 332
        versionName = "2.3.3.6"
        // DexKit ships a native library; the module only runs in ARM host processes.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    signingConfigs {
        if (!releaseKeystorePath.isNullOrBlank()) {
            create("release") {
                storeFile = file(releaseKeystorePath)
                check(storeFile!!.isFile) { "Release keystore file does not exist." }
                fun signingSecret(name: String): String =
                    providers.environmentVariable(name).orNull
                        ?.takeIf { it.isNotBlank() }
                        ?: error("Release signing requires $name.")
                storePassword = signingSecret("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = signingSecret("ANDROID_KEY_ALIAS")
                keyPassword = signingSecret("ANDROID_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        configureEach {
            buildConfigField("boolean", "INPUT_DIAGNOSTICS", "false")
        }
        release {
            if (!releaseKeystorePath.isNullOrBlank()) {
                signingConfig = signingConfigs.getByName("release")
            }
            // Enable shrinking after the prototype and diagnostic variants copy the release defaults.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            isMinifyEnabled = false
        }
    }
    buildFeatures {
        buildConfig = true
        compose = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
        encoding = "UTF-8"
    }
}

dependencies {
    compileOnly(files("libs/libxposed-api-102.0.0.jar"))
    implementation("io.github.libxposed:service:102.0.0")
    implementation("org.luckypray:dexkit:2.3.0")
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
}
