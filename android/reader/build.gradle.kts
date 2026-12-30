plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 차번호 인식 전용 작은 앱 (접근성 권한만).
// ※ 업데이트하면 안드로이드가 접근성을 꺼 버리므로, 이 앱은 거의 바꾸지 않음.
//    정말 바꿔야 할 때만 아래 번호를 올리고, 본 앱 AccessKeeper.READER_VERSION도 같이 올릴 것.
evaluationDependsOn(":app")

android {
    namespace = "kr.sy.announcer.reader"
    compileSdk = 35

    defaultConfig {
        applicationId = "kr.sy.announcer.reader"
        minSdk = 26
        targetSdk = 35
        versionCode = 20
        versionName = "2.1"
    }

    signingConfigs {
        create("release") {
            // 본체의 배포 서명 설정을 그대로 사용한다.
            initWith(project(":app").extensions.getByType<com.android.build.api.dsl.ApplicationExtension>()
                .signingConfigs.getByName("release"))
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
    // 테스트: 휴대폰 없이 가짜 카호스 화면(기록 재생)으로 입고 자동화 검증 (./gradlew :reader:testDebugUnitTest)
    testOptions { unitTests.isIncludeAndroidResources = false }
}

// Robolectric 안드로이드 이미지(android-all)를 테스트 중에 Maven에서 직접 받으면 가끔 429(요청 많음)로 실패함
// → Gradle 의존성으로 받아(캐시됨) 폴더에 두고, 테스트는 그 폴더에서만 읽게(offline)
// 같은 이름의 두 버전은 Gradle이 높은 것 하나만 고르므로 설정을 나눔
val robolectricJars14: Configuration by configurations.creating { isTransitive = false }
val robolectricJars15: Configuration by configurations.creating { isTransitive = false }

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    robolectricJars14("org.robolectric:android-all-instrumented:14-robolectric-10818077-i7")
    robolectricJars15("org.robolectric:android-all-instrumented:15-robolectric-12650502-i7")
}

val robolectricDir = layout.buildDirectory.dir("robolectric-jars")
val copyRobolectricJars by tasks.registering(Copy::class) {
    from(robolectricJars14, robolectricJars15)
    into(robolectricDir)
}

tasks.withType<Test>().configureEach {
    dependsOn(copyRobolectricJars)
    systemProperty("robolectric.offline", "true")
    systemProperty("robolectric.dependency.dir", robolectricDir.get().asFile.absolutePath)
}
