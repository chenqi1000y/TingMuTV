plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "tv.tingmu.shell"
    compileSdk = 35

    defaultConfig {
        applicationId = "tv.tingmu.offlinedemo"
        minSdk = 23
        targetSdk = 34
        versionCode = 1
        versionName = "0.1-demo"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.13" }
}

// T04 only has an offline debug entry point. Do not publish a simulated release.
androidComponents { beforeVariants(selector().withBuildType("release")) { it.enable = false } }

dependencies {
    debugImplementation("androidx.activity:activity-compose:1.9.3")
    debugImplementation("androidx.tv:tv-material:1.0.0")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4:1.6.8")
}
