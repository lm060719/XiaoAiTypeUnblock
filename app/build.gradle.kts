plugins {
    id("com.android.application")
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
        // DexKit ships a native library for several ABIs; only the 64-bit ARM slice is
        // kept, because the HyperOS host process that loads this module is arm64 and the
        // other slices would only add dead weight to the APK.
        ndk { abiFilters += "arm64-v8a" }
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
        release {
            if (!releaseKeystorePath.isNullOrBlank()) {
                signingConfig = signingConfigs.getByName("release")
            }
            // Release shrinks and strips; debug keeps names and symbols for diagnostics.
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
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
        encoding = "UTF-8"
    }
}

dependencies {
    // Vendored on purpose. libxposed publishes only io.github.libxposed.service.* in its
    // service and interface aars, and its :interface dependency is runtime-scoped (the
    // service module metadata lists it under the runtime variant only), so the
    // io.github.libxposed.api.* classes that XposedModule and XposedInterface come from
    // exist in no Maven artifact. This jar is the compile-time provider; the framework
    // supplies the same classes at runtime. Removing it breaks the build.
    compileOnly(files("libs/libxposed-api-102.0.0.jar"))
    implementation("io.github.libxposed:service:102.0.0")
    implementation("org.luckypray:dexkit:2.3.0")
}
