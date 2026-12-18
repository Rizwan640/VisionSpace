plugins {
    id("com.android.application")
}

android {
    namespace = "com.rizwan.visionspace"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.rizwan.visionspace"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0-alpha"
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("com.google.ar:core:1.58.0")
}
