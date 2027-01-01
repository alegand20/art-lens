plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    // It reads google-services.json, which is not in Git: see README.
    alias(libs.plugins.google.services)
}

// The mock cloud on the computer. For another one: -PcloudUrl=https://...
val cloudUrl: String = providers.gradleProperty("cloudUrl").getOrElse("http://localhost:8100")

android {
    namespace = "it.artlens.mobile"
    compileSdk = 37

    defaultConfig {
        applicationId = "it.artlens.mobile"
        minSdk = 28
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // OpenCV ships native code for four architectures. Phones and the emulator on Apple Silicon are arm64.
        ndk { abiFilters += "arm64-v8a" }
        buildConfigField("String", "CLOUD_URL", "\"$cloudUrl\"")
    }

    buildTypes {
        // Accounts of the Firebase simulator on the computer, see README. A release never uses them.
        debug { buildConfigField("boolean", "SIMULATED_ACCOUNTS", "${project.hasProperty("simulatedAccounts")}") }
        release { buildConfigField("boolean", "SIMULATED_ACCOUNTS", "false") }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    // The model is already compact: compressing it would only make the first start slower.
    androidResources { noCompress += "onnx" }

    // The test of a new version of the tables starts from the old one.
    sourceSets { getByName("androidTest").assets.srcDir("$projectDir/schemas") }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// The tables of the history and of the active itinerary are written in schemas/, to change them later without losing the rows.
ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.coroutines.android)
    implementation(libs.coroutines.play.services)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.opencv)
    implementation(libs.onnxruntime.android)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.compose)
    implementation(libs.play.location)
    implementation(libs.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.okhttp.coroutines)
    implementation(libs.room.ktx)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.maplibre)
    ksp(libs.room.compiler)

    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.coroutines.test)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.room.testing)
}
