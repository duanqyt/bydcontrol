plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.dphonor.roadbook.protocol"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(project(":core"))
    // ROADMAP S1：DK/tokens 加密工具在 data 层（SecretStore/DkPrefCompat）
    implementation(project(":data"))
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlinx.coroutines.test)
    // AGP 的 mockable android.jar 会把 org.json stub 成空实现；单测用真实实现替代
    testImplementation("org.json:json:20240303")
}

tasks.withType(org.gradle.api.tasks.compile.JavaCompile::class.java).configureEach {
    options.compilerArgs.add("-Xlint:none")
}

// 测试基建修复（2026-12-03）：同 core——中文路径 + GBK 系统编码导致 JUnit worker ClassNotFound。
tasks.withType<Test>().configureEach {
    jvmArgs(
        "-Dfile.encoding=UTF-8",
        "-Dsun.jnu.encoding=UTF-8",
        "-Duser.language=en",
        "-Duser.country=US",
    )
}
