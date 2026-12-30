import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose)
    alias(libs.plugins.serialization)
    alias(libs.plugins.roborazzi)
}

/** The number of commits, so every release installs over the last; 1 without git or its whole history. */
val commits = runCatching {
    fun git(vararg args: String) = providers.exec { commandLine("git", *args); isIgnoreExitValue = true }.standardOutput.asText.get().trim()
    if (git("rev-parse", "--is-shallow-repository") == "false") git("rev-list", "--count", "HEAD").toInt() else 1
}.getOrDefault(1)

android {
    namespace = "dev.doorman"
    compileSdk = 37
    compileSdkMinor = 2 // the Compose libraries need Android 37.1 or later to compile against

    defaultConfig {
        applicationId = "dev.doorman"
        minSdk = 33
        targetSdk = 36
        versionCode = commits
        versionName = "0.1.$commits"
    }

    signingConfigs {
        // GitHub signs the releases with its DOORMAN_KEYSTORE secret. Elsewhere it's that computer's debug key.
        System.getenv("DOORMAN_KEYSTORE_FILE")?.let { key ->
            create("release") {
                storeFile = file(key); storePassword = "android"; keyAlias = "doorman"; keyPassword = "android"
            }
        }
    }

    buildTypes {
        getByName("release") {
            // Only to leave out what isn't used, mostly thousands of icons: 49 MB without. Nothing is renamed or rewritten.
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "keep.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    kotlin {
        compilerOptions {
            jvmTarget = JvmTarget.fromTarget("17")
            optIn.addAll(
                "androidx.compose.material3.ExperimentalMaterial3Api",
                "androidx.compose.material3.ExperimentalMaterial3ExpressiveApi",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
        aidl = true // the Essentials Island (com.sameerasw.island)
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { it.maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4); it.systemProperty("robolectric.pixelCopyRenderMode", "hardware") } // so that the glass is in the pictures
        }
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material3.adaptive)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    implementation(libs.hiddenapibypass)
    implementation(libs.zxing)
    implementation(libs.gson)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
