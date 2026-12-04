plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "kr.sy.announcer"
    compileSdk = 35

    defaultConfig {
        applicationId = "kr.sy.announcer"
        minSdk = 26
        targetSdk = 35
        // GitHub에서 자동으로 빌드할 때는 번호가 저절로 올라감 (PC에서 직접 빌드하면 1.2.0)
        versionCode = (System.getenv("VERSION_CODE") ?: "10200").toInt()
        versionName = System.getenv("VERSION_NAME") ?: "1.2.0"
    }

    signingConfigs {
        create("release") {
            storeFile = file("release.jks")
            storePassword = "syannouncer"
            keyAlias = "sy"
            keyPassword = "syannouncer"
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
        getByName("debug") {
            signingConfig = signingConfigs.getByName("release")
        }
    }

    buildFeatures { buildConfig = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    lint { abortOnError = false; checkReleaseBuilds = false }
}

dependencies {
    implementation("androidx.core:core:1.13.1")
}
