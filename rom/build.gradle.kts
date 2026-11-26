plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "me.edfork.ohoplus.rom"
    compileSdk = 37

    defaultConfig {
        minSdk = 34
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":core"))
    compileOnly(project(":hidden-api"))
}
