plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// GitHub Actions passes the build number in, so every build gets a higher
// version and the in-app updater can tell it's newer. Local builds use 1.
val buildNumber = (project.findProperty("buildNumber") as String?)?.toIntOrNull() ?: 1

// The signing key comes from GitHub Secrets (see README). Every update must be
// signed with the SAME key, or Android refuses to install it over the old app.
val keystoreFile = System.getenv("SIGNING_KEYSTORE_PATH")?.let { file(it) }

android {
    namespace = "com.christian.copiloto"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.christian.copiloto"
        minSdk = 26
        targetSdk = 35
        versionCode = buildNumber
        versionName = "0.1.$buildNumber"
    }

    signingConfigs {
        if (keystoreFile != null && keystoreFile.exists()) {
            create("release") {
                storeFile = keystoreFile
                storePassword = System.getenv("SIGNING_STORE_PASSWORD")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

// Kept light on purpose: built-in Android APIs, plus Google's on-device
// translator (free, works offline once the language pack is downloaded).
dependencies {
    implementation("com.google.mlkit:translate:17.0.3")
    testImplementation("junit:junit:4.13.2")
}
