import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

/**
 * Release signing material, from `key.properties` at the repo root or the matching env vars.
 *
 * Both are outside version control (see .gitignore), so the keystore and its passwords never land in
 * the repository. A clone without them still builds — the release APK just comes out unsigned.
 */
val releaseKeystore = Properties().apply {
    val f = rootProject.file("key.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

fun signingValue(key: String, env: String): String? =
    releaseKeystore.getProperty(key) ?: System.getenv(env)

android {
    namespace = "com.hilight.studio"
    // Match the F-Droid build recipe even when a newer Android 37 minor SDK is installed locally.
    compileSdk { version = release(37) { minorApiLevel = 0 } }

    defaultConfig {
        applicationId = "com.hilight.studio"
        // HiLight is a Pixel 11 / Android 17 feature. Keeping this floor aligned with the
        // supported hardware prevents installation on devices the renderer cannot support.
        minSdk = 37
        targetSdk = 37
        versionCode = 21
        versionName = "1.0.19-rc.1"
    }

    signingConfigs {
        create("release") {
            val store = signingValue("storeFile", "HILIGHT_STORE_FILE")
            if (store != null) {
                storeFile = file(store)
                storePassword = signingValue("storePassword", "HILIGHT_STORE_PASSWORD")
                keyAlias = signingValue("keyAlias", "HILIGHT_KEY_ALIAS")
                keyPassword = signingValue("keyPassword", "HILIGHT_KEY_PASSWORD")
            }
        }
    }

    // Keep one shared app while removing store-specific distribution features from Play builds.
    flavorDimensions += "store"
    productFlavors {
        create("github") {
            dimension = "store"
            buildConfigField("boolean", "UPDATE_CHECK", "true")
        }
        create("play") {
            dimension = "store"
            applicationId = "com.highlight.studio"
            buildConfigField("boolean", "UPDATE_CHECK", "false")
        }
    }

    buildTypes {
        release {
            optimization {
                enable = true
            }
            // Public APKs use the permanent release certificate when signing material is present
            // and remain non-debuggable. The stable certificate enables future in-place updates;
            // Play Protect reputation checks are separate and are not guaranteed by signing alone.
            signingConfig = signingConfigs.getByName("release").takeIf { it.storeFile != null }
        }
    }

    buildFeatures {
        compose = true
        aidl = true
        buildConfig = true
    }

    sourceSets {
        // The renderer core is shared with the adb host, which is compiled separately into a dex by
        // scripts/build-helper.sh. Including it here also means AdbHelper ships inside the APK, so
        // the adb command can run straight out of the installed app with nothing to push.
        getByName("main").java.srcDir("../core/src")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests {
            // Robolectric tests need merged resources; plain JVM tests ignore them.
            isIncludeAndroidResources = true
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.core:core-ktx:1.19.0")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    add("playImplementation", "com.google.android.play:app-update:2.1.0")
    add("playImplementation", "com.google.android.play:app-update-ktx:2.1.0")
    add("playImplementation", "com.android.billingclient:billing:9.1.0")
    testImplementation("junit:junit:4.13.2")
    // Android's org.json methods are framework stubs in local JVM tests; this supplies the real
    // implementation for preference/state round-trip tests and is not packaged in the APK.
    testImplementation("org.json:json:20260814")

    // Test-only, never packaged: Robolectric runs the real Compose UI on the JVM. ui-test-manifest only
    // adds the empty test activity to debug builds.
    testImplementation(platform("androidx.compose:compose-bom:2026.09.00"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("org.robolectric:robolectric:4.18.1")
    // Espresso 3.5 (what compose ui-test pulls in) reflects on InputManager.getInstance(), gone in API 37.
    testImplementation("androidx.test.espresso:espresso-core:3.7.0")
    testImplementation("androidx.test:core:1.7.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
