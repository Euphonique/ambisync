import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

// Example capture plugin for AmbiSync (see docs/plugins.md): a moving test pattern.
// Deliberately without any library, so it reads as a template for your own plugin.
android {
    namespace = "app.ambisync.plugin.sample"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.ambisync.plugin.sample"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Signed with the debug key here; sign a real plugin with your own key.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}
