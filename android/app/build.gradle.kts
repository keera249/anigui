import org.gradle.api.GradleException
import java.io.File
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) {
        f.inputStream().use { load(it) }
    }
}

fun secretProp(key: String): String =
    System.getenv(key)?.trim()?.takeIf { it.isNotEmpty() }
        ?: localProps.getProperty(key)?.trim()?.takeIf { it.isNotEmpty() }
        ?: ""

fun quoteForBuildConfig(v: String): String =
    "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    namespace = "com.anigui.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.anigui.app"
        minSdk = 24
        targetSdk = 35
        versionCode = 107
        versionName = "2.0.0"

        buildConfigField("String", "SUBDL_API_KEY", quoteForBuildConfig(secretProp("SUBDL_API_KEY")))
        buildConfigField("String", "SUBSOURCE_API_KEY", quoteForBuildConfig(secretProp("SUBSOURCE_API_KEY")))

        vectorDrawables {
            useSupportLibrary = true
        }
    }

    val releaseKeystorePath = secretProp("ANIGUI_KEYSTORE_PATH")
    val releaseKeystoreFile: File = if (releaseKeystorePath.isNotEmpty()) {
        File(releaseKeystorePath)
    } else {
        rootProject.file("ani-gui-release.jks")
    }
    val releaseStorePass = secretProp("ANIGUI_KEYSTORE_PASS")
    val releaseKeyPass = secretProp("ANIGUI_KEY_PASS")
    val releaseKeyAlias = secretProp("ANIGUI_KEY_ALIAS").ifEmpty { "anigui" }

    signingConfigs {
        create("release") {
            if (releaseKeystoreFile.exists() && releaseStorePass.isNotEmpty() && releaseKeyPass.isNotEmpty()) {
                storeFile = releaseKeystoreFile
                storePassword = releaseStorePass
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            val isReleaseTask = gradle.startParameter.taskNames.any {
                it.contains("release", ignoreCase = true)
            }
            if (!releaseKeystoreFile.exists()) {
                if (isReleaseTask) {
                    throw GradleException(
                        "Missing release keystore at ${releaseKeystoreFile.absolutePath}. " +
                            "Refusing to fall back to debug signing because mismatched signatures break in-app updates."
                    )
                }
            } else if (releaseStorePass.isEmpty() || releaseKeyPass.isEmpty()) {
                if (isReleaseTask) {
                    throw GradleException(
                        "Missing release signing credentials. Set ANIGUI_KEYSTORE_PASS and ANIGUI_KEY_PASS " +
                            "in android/local.properties or environment variables."
                    )
                }
            } else {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.documentfile:documentfile:1.0.1")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.5.1")
    implementation("androidx.media3:media3-muxer:1.5.1")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}
