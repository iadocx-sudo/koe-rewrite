// 自動テスト専用：Operaの代役（配布しない）
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.opera.browser"
    compileSdk = 34
    defaultConfig { applicationId = "com.opera.browser"; minSdk = 28; targetSdk = 34 }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
