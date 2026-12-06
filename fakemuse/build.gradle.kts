// 자동 시험용 가짜 Muse 앱 빌드 설정 (태정님 폰에는 설치하지 않음)
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "dev.notaejung.fakemuse"
    compileSdk = 35
    defaultConfig {
        applicationId = "dev.notaejung.fakemuse"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
