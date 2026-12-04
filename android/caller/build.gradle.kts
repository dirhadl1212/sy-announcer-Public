plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 안내방송 앱 대신 실제로 전화를 거는 작은 도우미 (접근성 권한 없음)
android {
    namespace = "kr.sy.announcer.caller"
    compileSdk = 35

    defaultConfig {
        applicationId = "kr.sy.announcer.caller"
        minSdk = 26
        targetSdk = 35
        versionCode = (System.getenv("VERSION_CODE") ?: "10200").toInt()
        versionName = System.getenv("VERSION_NAME") ?: "1.2.0"
    }

    signingConfigs {
        create("release") {
            storeFile = file("../app/release.jks")
            storePassword = "syannouncer"
            keyAlias = "sy"
            keyPassword = "syannouncer"
        }
    }
    buildTypes {
        getByName("release") { isMinifyEnabled = false; signingConfig = signingConfigs.getByName("release") }
        getByName("debug") { signingConfig = signingConfigs.getByName("release") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint { abortOnError = false; checkReleaseBuilds = false }
}
