plugins {
    id("com.android.application")
}

android {
    namespace = "io.github.seewoassistant.auraunlock"
    compileSdk = 37

    defaultConfig {
        applicationId = "io.github.seewoassistant.auraunlock"
        minSdk = 24
        targetSdk = 37
        versionCode = 3
        versionName = "0.2.1"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

}
