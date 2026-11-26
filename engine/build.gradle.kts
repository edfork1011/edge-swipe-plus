plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "me.edfork.ohoplus.engine"
    compileSdk = 37

    defaultConfig {
        minSdk = 34
    }

    buildFeatures {
        aidl = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":rom"))
    compileOnly(project(":hidden-api"))
    compileOnly(libs.libxposed.api)
}
