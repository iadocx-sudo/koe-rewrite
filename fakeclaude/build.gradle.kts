plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.anthropic.claude"; compileSdk = 35
    defaultConfig { applicationId = "com.anthropic.claude"; minSdk = 29; targetSdk = 34; versionCode = 1; versionName = "fake" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
