plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val runNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()

android {
    namespace = "jp.himmel.siteblock"
    compileSdk = 34

    defaultConfig {
        applicationId = "jp.himmel.siteblock"
        minSdk = 28
        targetSdk = 34
        versionCode = runNumber
        versionName = "2.0.$runNumber"
    }

    signingConfigs {
        create("rel") {
            storeFile = file("block.jks")
            storePassword = "block1234"
            keyAlias = "block"
            keyPassword = "block1234"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("rel")
        }
        debug {
            signingConfig = signingConfigs.getByName("rel")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
