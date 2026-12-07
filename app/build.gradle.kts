import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

val envKeystorePath = keystoreProperties.getProperty("storeFile")
    ?.takeIf { it.isNotBlank() }
    ?: System.getenv("SIGNING_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }
val envStorePassword = keystoreProperties.getProperty("storePassword")
    ?.takeIf { it.isNotBlank() }
    ?: System.getenv("SIGNING_STORE_PASSWORD")?.takeIf { it.isNotBlank() }
val envKeyAlias = keystoreProperties.getProperty("keyAlias")
    ?.takeIf { it.isNotBlank() }
    ?: System.getenv("SIGNING_KEY_ALIAS")?.takeIf { it.isNotBlank() }
val envKeyPassword = keystoreProperties.getProperty("keyPassword")
    ?.takeIf { it.isNotBlank() }
    ?: System.getenv("SIGNING_KEY_PASSWORD")?.takeIf { it.isNotBlank() }

val resolvedEnvKeystoreFile = envKeystorePath?.let { path ->
    val f = File(path)
    if (f.isAbsolute) f else rootProject.file(path)
}?.takeIf { it.exists() }

val hasEnvKeystore = resolvedEnvKeystoreFile != null &&
    !envStorePassword.isNullOrBlank() &&
    !envKeyAlias.isNullOrBlank() &&
    !envKeyPassword.isNullOrBlank()

val repoSelfSignFile = file("signing/pulse-selfsign.jks")
val hasRepoSelfSign = repoSelfSignFile.exists()
val hasSelfSignConfig = hasEnvKeystore || hasRepoSelfSign

android {
    namespace = "io.kuryx.pulse"
    compileSdk = 37

    defaultConfig {
        applicationId = "io.kuryx.pulse"
        minSdk = 29
        targetSdk = 37
        versionCode = 9
        versionName = "0.4.5"
    }

    signingConfigs {
        if (hasSelfSignConfig) {
            create("selfSign") {
                if (hasEnvKeystore) {
                    storeFile = resolvedEnvKeystoreFile
                    storePassword = envStorePassword
                    keyAlias = envKeyAlias
                    keyPassword = envKeyPassword
                } else {
                    storeFile = repoSelfSignFile
                    storePassword = "pulse-selfsign"
                    keyAlias = "pulse-selfsign"
                    keyPassword = "pulse-selfsign"
                }
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            if (hasSelfSignConfig) {
                signingConfig = signingConfigs.getByName("selfSign")
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = if (hasSelfSignConfig) {
                signingConfigs.getByName("selfSign")
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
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
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    compileOnly(libs.libxposed.api)
    implementation(libs.libxposed.service)
}
