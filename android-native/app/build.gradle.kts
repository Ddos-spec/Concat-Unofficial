import org.gradle.api.tasks.testing.logging.TestExceptionFormat

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("io.github.takahirom.roborazzi")
}

android {
    namespace = "org.standalones.concat.spike"
    compileSdk = 35

    // The asset pack's sounds, when `scripts/assets/build_pack.py --android
    // app/build/cipcit-pack-assets` has put them there before the build.
    sourceSets.getByName("main").assets.srcDir("build/cipcit-pack-assets")

    defaultConfig {
        applicationId = "app.cipcit.editor"
        minSdk = 26
        targetSdk = 35
        versionCode = 10
        versionName = "1.0.8-qc-verified"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            val requestedAbis = providers.gradleProperty("concat.abis").orNull
                ?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
            require(requestedAbis == null || requestedAbis.isNotEmpty()) {
                "concat.abis must contain at least one ABI"
            }
            abiFilters += requestedAbis ?: listOf("armeabi-v7a", "arm64-v8a", "x86_64")
        }
    }

    signingConfigs {
        getByName("debug") {
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
        val keystorePath = providers.gradleProperty("concat.keystorePath").orNull
            ?: System.getenv("CONCAT_KEYSTORE_PATH")
        if (!keystorePath.isNullOrBlank()) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = providers.gradleProperty("concat.storePassword").orNull
                    ?: System.getenv("CONCAT_KEYSTORE_PASSWORD")
                keyAlias = providers.gradleProperty("concat.keyAlias").orNull
                    ?: System.getenv("CONCAT_KEY_ALIAS")
                keyPassword = providers.gradleProperty("concat.keyPassword").orNull
                    ?: System.getenv("CONCAT_KEY_PASSWORD")
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            // Conscrypt, installed by Robolectric, cannot read the binary curves the JDK's TLS
            // lists at start-up, which broke the desktop link tests' far end depending on order.
            all { it.systemProperty("robolectric.conscryptMode", "OFF") }
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += "**/*.so"
        }
    }
}

// A failed assertion says what differed in the build log, not only that it did.
tasks.withType<Test>().configureEach {
    testLogging {
        events("failed")
        exceptionFormat = TestExceptionFormat.FULL
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("net.java.dev.jna:jna:5.17.0@aar")
    implementation("androidx.media3:media3-transformer:1.5.1")
    implementation("androidx.media3:media3-effect:1.5.1")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("org.jcodec:jcodec:0.2.5")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    // On-device person segmentation; the model ships inside the APK.
    implementation("com.google.mlkit:segmentation-selfie:16.0.0-beta6")
    // On-device translation for two-language captions; models are fetched on first use.
    implementation("com.google.mlkit:translate:17.0.3")
    testImplementation("junit:junit:4.13.2")
    // JVM screenshot harness (no device): Robolectric native graphics + Roborazzi
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.43.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.43.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-junit-rule:1.43.0")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
