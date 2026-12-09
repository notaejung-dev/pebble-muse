// 폰 앱 "Pebble 기록" 빌드 설정
plugins {
    id("com.android.application")
}

android {
    namespace = "dev.notaejung.pebblenotes"
    compileSdk = 37

    defaultConfig {
        applicationId = "dev.notaejung.pebblenotes"
        minSdk = 26          // 안드로이드 8 이상
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    // 서명: 항상 같은 열쇠로 서명해야 새 버전을 지우지 않고 덮어 설치할 수 있음
    // (빌드 컴퓨터가 ci/signing.keystore.b64 를 풀어 android/signing.keystore 로 만들어 둠)
    signingConfigs {
        create("fixed") {
            storeFile = file("signing.keystore")
            storePassword = "pebblenotes"
            keyAlias = "pebblenotes"
            keyPassword = "pebblenotes"
        }
    }
    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("fixed")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // 1시간마다 확인할 일정이 생겼는지 보고 알림 (배터리 아끼는 안드로이드 예약 작업)
    implementation("androidx.work:work-runtime-ktx:2.10.1")
}

// 코틀린 컴파일 대상: 자바 17
kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
