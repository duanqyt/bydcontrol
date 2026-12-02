plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.dphonor.roadbook"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.dphonor.roadbook"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 13
        versionName = "0.1.0-b13-log"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)

    implementation(project(":core"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(project(":data"))
    implementation(project(":protocol"))
    implementation(project(":designsystem"))
    implementation(project(":features:home"))
    implementation(project(":features:ble"))
    implementation(project(":features:trips"))
    implementation(project(":features:account"))
    implementation(project(":features:settings"))
    implementation(project(":features:onboarding"))
    implementation(project(":widget"))
    implementation(project(":service"))
}

