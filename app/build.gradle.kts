import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "app.ambisync"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.ambisync"
        // Android 8.0: covers practically all Android TV / Google TV devices in use.
        minSdk = 26
        targetSdk = 35
        versionCode = 46
        versionName = "1.0.44"
    }

    // Release key lives outside the repo; paths/passwords come from ~/.gradle/gradle.properties.
    val keystore = providers.gradleProperty("AMBISYNC_KEYSTORE").orNull
    signingConfigs {
        if (keystore != null) {
            create("release") {
                storeFile = file(keystore)
                storePassword = providers.gradleProperty("AMBISYNC_KEYSTORE_PASSWORD").get()
                keyAlias = providers.gradleProperty("AMBISYNC_KEY_ALIAS").get()
                keyPassword = providers.gradleProperty("AMBISYNC_KEY_PASSWORD").get()
            }
        }
    }

    buildTypes {
        release {
            // No shrinking: hidden APIs, reflection and BouncyCastle would need careful keep rules.
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources {
            excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/versions/9/OSGI-INF/MANIFEST.MF")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

/**
 * Copies the capture helper APK into the app's assets as `ambisync-helper.jar`.
 * The app pushes it to /data/local/tmp at runtime and starts it via ADB.
 */
abstract class BundleCaptureHelper : DefaultTask() {
    @get:InputDirectory
    abstract val apkDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val apk = apkDir.get().asFile.listFiles { f -> f.extension == "apk" }?.singleOrNull()
            ?: error("Capture helper APK not found in ${apkDir.get().asFile}")
        val out = outputDir.get().asFile
        out.deleteRecursively()
        out.mkdirs()
        apk.copyTo(File(out, "ambisync-helper.jar"))
    }
}

val bundleCaptureHelper = tasks.register<BundleCaptureHelper>("bundleCaptureHelper") {
    dependsOn(":capture-helper:assembleRelease")
    apkDir.set(project(":capture-helper").layout.buildDirectory.dir("outputs/apk/release"))
    outputDir.set(layout.buildDirectory.dir("generated/helperAssets"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(bundleCaptureHelper, BundleCaptureHelper::outputDir)
    }
}

// Release APK: TVs use ARM. The TLS/pairing native libraries for x86 (only emulators) are left out,
// which saves ~6 MB; on x86 the app still runs, only wireless-debugging pairing is unavailable.
androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        variant.packaging.jniLibs.excludes.addAll(
            listOf("lib/x86/libconscrypt_jni.so", "lib/x86_64/libconscrypt_jni.so", "lib/x86/libspake2.so", "lib/x86_64/libspake2.so"),
        )
    }
}

dependencies {
    implementation(project(":core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.dadb)
    implementation(libs.bouncycastle.tls)
    implementation(libs.bouncycastle.prov)
    implementation(libs.bouncycastle.pkix)
    // Wireless debugging (pairing code, TLS). Its own BouncyCastle variant would clash with ours.
    implementation(libs.libadb) { exclude(group = "org.bouncycastle") }
    implementation(libs.conscrypt)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.tv.material)
    debugImplementation(libs.compose.ui.tooling)
}
