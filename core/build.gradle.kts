plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    api(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlinx.coroutines.test)
}

// 测试基建修复（2026-12-03）：仓库路径含中文（.../BYD控车/...）。Gradle daemon
// （file.encoding=UTF-8）把 worker classpath @argfile 写成 UTF-8，而 JDK17 java
// 启动器按系统默认 GBK 解码 argfile → 中文路径损坏 → 所有测试 ClassNotFound。
// sun.jnu.encoding 参与 JDK 启动器对 argfile 的解码（受系统 locale 影响），
// 与 file.encoding 一并显式设为 UTF-8，覆盖 GBK 系统默认。
tasks.withType<Test>().configureEach {
    jvmArgs(
        "-Dfile.encoding=UTF-8",
        "-Dsun.jnu.encoding=UTF-8",
        "-Duser.language=en",
        "-Duser.country=US",
    )
}

