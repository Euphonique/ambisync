plugins {
    alias(libs.plugins.android.application)
}

// Built as an APK, but never installed: the APK (it contains the dex) is pushed to
// /data/local/tmp and started with `app_process` under the shell UID (same principle as scrcpy-server).
android {
    namespace = "app.ambisync.helper"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.ambisync.helper"
        minSdk = 21
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    lint {
        // Hidden APIs are accessed via reflection on purpose.
        abortOnError = false
    }
}
