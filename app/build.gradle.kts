plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// 앱 푸시(FCM): Firebase 콘솔에서 받은 google-services.json 을 app/ 폴더에 두면 켜진다.
// 없으면 푸시 없이 빌드된다 (AI 커넥터 정리는 앱으로 돌아올 때·15분마다 가져옴).
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
} else {
    logger.warn("app/google-services.json 이 없어 푸시 알림 없이 빌드합니다")
}

android {
    namespace = "com.studynote.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.studynote.app"
        minSdk = 29          // Galaxy Tab S6 Lite 이상 (Android 10+)
        targetSdk = 35
        versionCode = 8
        versionName = "1.5.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // 갤럭시 탭은 ARM 기기이므로 x86 네이티브 라이브러리 제외 (APK 용량 절감)
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    buildTypes {
        release {
            // R8 로 축소 (Claude SDK 는 자체 R8 규칙을 포함). 개인 설치용으로 debug 키로 서명.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
                "META-INF/*.kotlin_module",
                "META-INF/native-image/**",
            )
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    val composeBom = platform("androidx.compose:compose-bom:2025.06.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.1")
    implementation("androidx.lifecycle:lifecycle-service:2.9.1")
    implementation("androidx.navigation:navigation-compose:2.9.0")

    // DB
    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.room:room-ktx:2.7.2")
    ksp("androidx.room:room-compiler:2.7.2")

    // 백그라운드 AI 처리 (Wi-Fi 연결 시)
    implementation("androidx.work:work-runtime-ktx:2.10.2")
    implementation("androidx.browser:browser:1.8.0")   // Begent 계정(SSO) 로그인 Custom Tabs

    // 카메라 + 사람 분리
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("com.google.mlkit:segmentation-selfie:16.0.0-beta6")

    // Claude API (공식 Java SDK)
    implementation("com.anthropic:anthropic-java:3.21.0")

    // 교재 ebook: EPUB 파싱 + 원서 온디바이스 번역 (ebookreader 앱과 같은 구성)
    implementation("org.jsoup:jsoup:1.18.3")
    implementation("com.google.mlkit:translate:17.0.3")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.10.2")

    // 앱 푸시: AI 가 커넥터로 정리를 저장하면 서버가 알린다 (google-services.json 이 있을 때만 동작)
    implementation(platform("com.google.firebase:firebase-bom:33.12.0"))
    implementation("com.google.firebase:firebase-messaging")
}
