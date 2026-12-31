plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Shizuku access shared by the System Replacements apps that need shell rights (Cleaner, App manager).
android {
    namespace = "org.sysreplace.shizuku"
    compileSdk = 35
    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; aidl = true }
}

dependencies {
    api(project(":common"))
    api(libs.shizuku.api)
    implementation(libs.shizuku.provider)
}
