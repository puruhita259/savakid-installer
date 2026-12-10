plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.savakid.installer"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.savakid.installer"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"

        val manifestUrl = (System.getenv("SAVAKID_JR_MANIFEST_URL")
            ?: (project.findProperty("savakid.jr.manifest.url") as? String))
            ?.takeIf { it.isNotBlank() }
            ?: "https://dl.savakidapp.com/jr/latest.json"

        val fallbackUrl = (System.getenv("SAVAKID_FALLBACK_MANIFEST_URL")
            ?: (project.findProperty("savakid.fallback.manifest.url") as? String))
            ?.takeIf { it.isNotBlank() }
            ?: "https://parentguard-cloud.pg-core.workers.dev/api/releases/latest?app_type=child"

        buildConfigField("String", "R2_MANIFEST_URL", "\"$manifestUrl\"")
        buildConfigField("String", "FALLBACK_MANIFEST_URL", "\"$fallbackUrl\"")
    }

    buildFeatures {
        buildConfig = true
    }

    signingConfigs {
        create("release") {
            val keystorePath = System.getenv("SAVAKID_INSTALLER_KEYSTORE_PATH")
            val keystorePassword = System.getenv("SAVAKID_INSTALLER_KEYSTORE_PASSWORD")
            val keyAlias = System.getenv("SAVAKID_INSTALLER_KEY_ALIAS")
            val keyPassword = System.getenv("SAVAKID_INSTALLER_KEY_PASSWORD")
            if (!keystorePath.isNullOrBlank() && file(keystorePath).exists()) {
                storeFile = file(keystorePath)
                storePassword = keystorePassword
                this.keyAlias = keyAlias
                this.keyPassword = keyPassword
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
            val releaseSigning = signingConfigs.getByName("release")
            if (releaseSigning.storeFile != null) {
                signingConfig = releaseSigning
            }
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

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
