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
        // ROADMAP E7：0.2.0-rc1 / code 20 预备（分发门禁见 docs/DISTRIBUTION-20261205.md §2）。
        versionCode = 20
        versionName = "0.2.0-rc1"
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

    // ROADMAP E7：release 签名占位——key 一律从环境变量或 gradle.properties 读取，
    // 不把真实凭据写进仓库。未配置时 release 构建明确报缺 key，而不是静默回退 debug key。
    signingConfigs {
        create("release") {
            val storeFilePath = System.getenv("BYDC_STORE_FILE")
                ?: (project.findProperty("BYDC_STORE_FILE") as String?)
            val storePasswordValue = System.getenv("BYDC_STORE_PASSWORD")
                ?: (project.findProperty("BYDC_STORE_PASSWORD") as String?)
            val keyAliasValue = System.getenv("BYDC_KEY_ALIAS")
                ?: (project.findProperty("BYDC_KEY_ALIAS") as String?)
            val keyPasswordValue = System.getenv("BYDC_KEY_PASSWORD")
                ?: (project.findProperty("BYDC_KEY_PASSWORD") as String?)
            if (storeFilePath != null) storeFile = file(storeFilePath)
            if (storePasswordValue != null) storePassword = storePasswordValue
            if (keyAliasValue != null) keyAlias = keyAliasValue
            if (keyPasswordValue != null) keyPassword = keyPasswordValue
        }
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
            // E7：签名配置就绪但 key 未配置时，assembleRelease 会因缺 keystore 失败
            //（显式报错优于硬编码凭据或误用 debug key）。用 debug key 临时出包时，
            // 命令行加 -PBYDC_STORE_FILE=... 指到 debug keystore，不走本配置。
            signingConfig = signingConfigs.getByName("release")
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

