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
        versionName = System.getenv("VERSION_NAME") ?: "10200" // 화면 버전 = 업데이트 번호 (2.100 이 2.1 로 보이던 문제)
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
    androidResources { noCompress += "tflite" }
}

dependencies {
    implementation("androidx.core:core:1.13.1")
    implementation("androidx.activity:activity:1.9.3")
    // 정비 사진 찍기 카메라
    implementation("androidx.camera:camera-core:1.4.1")
    implementation("androidx.camera:camera-camera2:1.4.1")
    implementation("androidx.camera:camera-lifecycle:1.4.1")
    implementation("androidx.camera:camera-view:1.4.1")
    implementation("androidx.camera:camera-video:1.4.1")
    // 번호판·계기판·전화번호 글자 읽기 (휴대폰 안에서, 사진을 밖으로 안 보냄)
    implementation("com.google.mlkit:text-recognition-korean:16.0.1")
    // 번호판 전용 인식기 (assets/plate_lpr.tflite, KR_LPR_TF GPLv3)
    implementation("org.tensorflow:tensorflow-lite:2.16.1")
    // 테스트: 카메라 글자 나누기(번호판·전화·계기판)를 휴대폰 없이 확인 (./gradlew :app:testDebugUnitTest)
    testImplementation("junit:junit:4.13.2")
}
