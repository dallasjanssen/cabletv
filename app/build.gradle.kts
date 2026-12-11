plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.dallas.cabletv"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.dallas.cabletv"
        minSdk = 26
        targetSdk = 35
        // CI passes -PversionCode=<run number> so every release is newer than the last.
        versionCode = (project.findProperty("versionCode") as? String)?.toIntOrNull() ?: 1
        versionName = "build $versionCode"

        // Lounge contract: signature check, log only in this release (see docs/lounge-contract.md).
        val loungeCertSha256 = (System.getenv("LOUNGE_CERT_SHA256") ?: project.findProperty("LOUNGE_CERT_SHA256") as? String).orEmpty().trim()
        val loungeCertEnforce = (System.getenv("LOUNGE_CERT_ENFORCE") ?: project.findProperty("LOUNGE_CERT_ENFORCE") as? String) == "true"
        buildConfigField("String", "LOUNGE_CERT_SHA256", "\"$loungeCertSha256\"")
        buildConfigField("boolean", "LOUNGE_CERT_ENFORCE", loungeCertEnforce.toString())
    }

    // Release signing reads its values from environment variables (or Gradle properties with the
    // same names), so the keystore and its passwords never live in the repository.
    //   CABLETV_KEYSTORE_PATH, CABLETV_KEYSTORE_PASSWORD, CABLETV_KEY_ALIAS, CABLETV_KEY_PASSWORD
    // If any are missing, the release build is produced unsigned, and debug builds are unaffected.
    signingConfigs {
        create("release") {
            fun setting(name: String): String? =
                (System.getenv(name) ?: providers.gradleProperty(name).orNull)?.takeIf { it.isNotBlank() }

            val path = setting("CABLETV_KEYSTORE_PATH")
            if (path != null) {
                storeFile = file(path)
                storePassword = setting("CABLETV_KEYSTORE_PASSWORD")
                keyAlias = setting("CABLETV_KEY_ALIAS")
                keyPassword = setting("CABLETV_KEY_PASSWORD")
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }


    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Only attach the signing config when a keystore was supplied.
            if (signingConfigs.getByName("release").storeFile != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        // The release build, but profileable: simpleperf can record it from the shell. Not debuggable, and CI
        // uploads it only as a build artifact, never as a release, so the in-app updater does not offer it.
        create("profiling") {
            initWith(getByName("release"))
            isProfileable = true
            matchingFallbacks += listOf("release")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.06.01"))
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.4.1")
    implementation("androidx.media3:media3-datasource:1.4.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    // Draws the sign-in QR code on the TV.
    implementation("com.google.zxing:core:3.5.3")
    // Lets a sideloaded install compile its Baseline Profile (added in a later change).
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")

    // ---- W4 test infrastructure: Robolectric plus Compose UI tests on the JVM. Additive block. ----
    // Robolectric 4.14.1 supports SDK levels up to 35 and runs on JDK 17 and 21.
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation(platform("androidx.compose:compose-bom:2026.06.01"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.test.ext:junit:1.2.1")
    // Supplies the manifest entry for the empty test activity that createComposeRule launches.
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    // ---- end W4 test infrastructure ----
}

// ---- W4 test infrastructure ----
android.testOptions {
    unitTests {
        // Robolectric needs the merged resources and manifest.
        isIncludeAndroidResources = true
    }
}
// ---- end W4 test infrastructure ----
