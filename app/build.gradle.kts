import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val barkSdkVersion = "0.30.1+bark-0.9.3"
val cdkVersion = "0.18.9"

android {
    namespace = "uk.co.jacksonsoftware.dosh"
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        applicationId = "uk.co.jacksonsoftware.dosh"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        buildConfigField("String", "BARK_VERSION", "\"$barkSdkVersion\"")
        buildConfigField("String", "CDK_VERSION", "\"$cdkVersion\"")
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }

    flavorDimensions += "network"
    productFlavors {
        create("signet") {
            dimension = "network"
            applicationIdSuffix = ".signet"
            versionNameSuffix = "-signet"
            resValue("string", "app_name", "Dosh Signet")
            buildConfigField("String", "NETWORK", "\"signet\"")
            buildConfigField("String", "ARK_SERVER", "\"https://ark.signet.2nd.dev\"")
            buildConfigField("String", "ESPLORA", "\"https://esplora.signet.2nd.dev\"")
            buildConfigField("String", "DEFAULT_MINTS", "\"https://testnut.cashu.space\"")
        }
        // Local stack from regtest/ (./regtest.sh), reached over USB via `adb reverse`.
        create("regtest") {
            dimension = "network"
            applicationIdSuffix = ".regtest"
            versionNameSuffix = "-regtest"
            resValue("string", "app_name", "Dosh Regtest")
            buildConfigField("String", "NETWORK", "\"regtest\"")
            buildConfigField("String", "ARK_SERVER", "\"http://127.0.0.1:3535\"")
            buildConfigField("String", "ESPLORA", "\"http://127.0.0.1:3002\"")
            buildConfigField("String", "DEFAULT_MINTS", "\"http://127.0.0.1:8085\"")
        }
        create("mainnet") {
            dimension = "network"
            resValue("string", "app_name", "Dosh")
            buildConfigField("String", "NETWORK", "\"mainnet\"")
            buildConfigField("String", "ARK_SERVER", "\"https://ark.second.tech\"")
            buildConfigField("String", "ESPLORA", "\"https://mempool.second.tech/api\"")
            // Numo's defaults. The first mint issues the Lightning fallback invoices.
            buildConfigField(
                "String",
                "DEFAULT_MINTS",
                "\"https://mint.minibits.cash/Bitcoin,https://mint.macadamia.cash,https://antifiat.cash,https://mint.cubabitcoin.org\"",
            )
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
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
        resValues = true
    }

    packaging {
        // Bark and CDK load their Rust libraries through JNA, which needs them extracted.
        jniLibs.useLegacyPackaging = true
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.navigation:navigation-compose:2.10.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    implementation("tech.second.bark:bark-android:$barkSdkVersion")
    implementation("org.cashudevkit:cdk-android:$cdkVersion")
    implementation("net.java.dev.jna:jna:5.19.1@aar")
    implementation("com.sunmi:printerlibrary:1.0.24")
    implementation("com.google.zxing:core:3.6.0")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20261213")
}
