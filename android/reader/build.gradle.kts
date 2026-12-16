plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 차번호 인식 전용 작은 앱 (접근성 권한만).
// ※ 업데이트하면 안드로이드가 접근성을 꺼 버리므로, 이 앱은 거의 바꾸지 않음.
//    정말 바꿔야 할 때만 아래 번호를 올리고, 본 앱 AccessKeeper.READER_VERSION도 같이 올릴 것.
android {
    namespace = "kr.sy.announcer.reader"
    compileSdk = 35

    defaultConfig {
        applicationId = "kr.sy.announcer.reader"
        minSdk = 26
        targetSdk = 35
        versionCode = 11
        versionName = "2.0"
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
