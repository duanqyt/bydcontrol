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

    // ROADMAP E5（任务板 T044）：release 构建开启代码收缩与资源收缩。
    // 启动耗时/日耗电指标需真机 measure（Macrobenchmark + battery historian），
    // 本机无法测量——E5 在 ROADMAP 标 partial。
    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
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

