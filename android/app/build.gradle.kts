plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "tv.tingmu.shell"
    compileSdk = 35

    defaultConfig {
        applicationId = "tv.tingmu.app"
        minSdk = 23
        targetSdk = 34
        versionCode = 1
        versionName = "0.2.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    flavorDimensions += "access"
    productFlavors {
        create("offline") {
            dimension = "access"
            applicationId = "tv.tingmu.offlinedemo"
            versionName = "0.1-demo"
        }
        create("online") { dimension = "access" }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.13" }
}

androidComponents {
    // Keep the historical offline debug install identity; never ship the demo as a release.
    beforeVariants(selector().withFlavor("access" to "offline").withBuildType("release")) {
        it.enable = false
    }
    onVariants(selector().withFlavor("access" to "online").withBuildType("debug")) {
        it.applicationId.set("tv.tingmu.app.hongguo.debug")
        val buildCode = providers.gradleProperty("tingmuOnlineDebugVersionCode").orNull
        if (buildCode != null) {
            val code = buildCode.toInt()
            require(code in 2..2_100_000_000) { "Invalid online Debug version code" }
            it.outputs.forEach { output ->
                output.versionCode.set(code)
                output.versionName.set("0.2.0-test.$code")
            }
        }
    }
    // No release signing configuration until the owner's release identity is available.
}

dependencies {
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.tv:tv-material:1.0.0")
    add("onlineImplementation", "androidx.webkit:webkit:1.13.0")
    add("onlineImplementation", "com.squareup.okhttp3:okhttp:4.12.1")
    add("onlineImplementation", "com.google.code.gson:gson:2.14.0")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4:1.6.8")
}
