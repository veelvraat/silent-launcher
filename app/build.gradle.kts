import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The upload key stays outside the repository (see .gitignore). Without it, release builds are unsigned.
val keystoreFile = rootProject.file("keystore.properties")
val keystore = Properties().apply { if (keystoreFile.exists()) keystoreFile.inputStream().use { load(it) } }

android {
    namespace = "io.github.veelvraat.silentlauncher"
    compileSdk = 36
    defaultConfig {
        applicationId = "io.github.veelvraat.silentlauncher"
        minSdk = 26
        targetSdk = 36
        versionCode = 15
        versionName = "0.15"
        // Only for internal app sharing; it can be installed next to the official version.
        applicationIdSuffix = ".internal"
        versionNameSuffix = "-internal"
    }
    signingConfigs {
        if (keystoreFile.exists()) create("release") {
            storeFile = rootProject.file(keystore.getProperty("storeFile"))
            storePassword = keystore.getProperty("storePassword")
            keyAlias = keystore.getProperty("keyAlias")
            keyPassword = keystore.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release")
        }
    }
    // Lists the translations in the system settings, where the language can be set per app.
    androidResources.generateLocaleConfig = true
    testOptions.unitTests.isIncludeAndroidResources = true
    // Robolectric keeps every Android version in memory, which is too much for the default 512 MB.
    testOptions.unitTests.all { it.maxHeapSize = "2g" }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation("org.mockito:mockito-core:5.20.0")
}
