// 폰 도우미 앱 빌드 설정
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "dev.notaejung.musehelper"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.notaejung.musehelper"
        minSdk = 26          // 안드로이드 8 이상
        targetSdk = 35
        versionCode = 2
        versionName = "0.2"
    }

    // 서명: 빌드할 때마다 같은 열쇠로 서명해야 새 버전을 지우지 않고 덮어 설치할 수 있음
    // (빌드 컴퓨터가 ci/signing.keystore.b64 를 풀어 helper/signing.keystore 로 만들어 둠)
    signingConfigs {
        create("fixed") {
            storeFile = file("signing.keystore")
            storePassword = "musehelper"
            keyAlias = "musehelper"
            keyPassword = "musehelper"
        }
    }
    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("fixed")
        }
    }
    buildFeatures {
        buildConfig = true   // BuildConfig.DEBUG 사용 (자동 시험 기능은 시험판에서만)
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // 시계 앱과 주고받기 (Pebble 앱 ↔ 이 앱): PebbleKit Android 2
    implementation("io.rebble.pebblekit2:client:1.3.2")
}

// 코틀린 컴파일 대상: 자바 17
kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
