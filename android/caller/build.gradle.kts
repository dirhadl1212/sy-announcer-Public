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
        // ※ 도우미는 전화·문자·연락처 권한이 있어 업데이트할 때마다 보안 검사에 걸리기 쉬움.
        //    그래서 도우미 코드를 실제로 바꿨을 때만 아래 번호를 올림 (본 앱 Contact.HELPER_VERSION도 같이).
        versionCode = 30001
        versionName = "3.1"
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
