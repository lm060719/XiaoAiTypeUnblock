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
        versionCode = 323
        versionName = "2.3.0.103"
        testInstrumentationRunner = "io.mo.xatype.Issue9DeviceInstrumentation"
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
        }
        debug {
            isMinifyEnabled = false
        }
        create("shapePrototype") {
            initWith(getByName("release"))
            signingConfig = getByName("release").signingConfig ?: signingConfigs.getByName("debug")
            versionNameSuffix = "-shape-prototype1"
            matchingFallbacks += "release"
        }
        create("keyboard18Prototype") {
            initWith(getByName("release"))
            signingConfig = getByName("release").signingConfig ?: signingConfigs.getByName("debug")
            versionNameSuffix = "-keyboard18-prototype4"
            matchingFallbacks += "release"
        }
        create("diagnostic") {
            initWith(getByName("release"))
            signingConfig = getByName("release").signingConfig ?: signingConfigs.getByName("debug")
            versionNameSuffix = "-tablet-compat-diag4"
            buildConfigField("boolean", "INPUT_DIAGNOSTICS", "true")
            matchingFallbacks += "release"
        }
        // Enable shrinking after the prototype and diagnostic variants copy the release defaults.
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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

androidComponents {
    beforeVariants(selector().withBuildType("release")) { variant ->
        variant.hostTests[com.android.build.api.variant.HostTestBuilder.UNIT_TEST_TYPE]?.enable = true
    }
}

dependencies {
    implementation("top.yukonga.miuix.kmp:miuix-ui-android:0.9.5-rc03")
    implementation("top.yukonga.miuix.kmp:miuix-blur-android:0.9.5-rc03")
    implementation("top.yukonga.miuix.kmp:miuix-material-android:0.9.5-rc03")
    implementation("org.jetbrains.compose.foundation:foundation:1.13.0-rc01")
    compileOnly(files("libs/libxposed-api-102.0.0.jar"))
    implementation("io.github.libxposed:service:102.0.0")
    implementation("com.github.MuntashirAkon:libadb-android:3.1.1")
    implementation("org.conscrypt:conscrypt-android:2.5.3")
    implementation("org.luckypray:dexkit:2.3.0")
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("androidx.activity:activity:1.13.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
