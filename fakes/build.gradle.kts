// 自動テスト専用：Claude / PayPay の代役（配布しない）
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "jp.himmel.fakes"
    compileSdk = 34
    defaultConfig { minSdk = 28; targetSdk = 34 }
    flavorDimensions += "app"
    productFlavors {
        create("claude") { applicationId = "com.anthropic.claude" }
        create("paypay") { applicationId = "jp.ne.paypay.android.app" }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
