// 顶层构建文件：只声明插件版本，不应用。
// 所有版本集中锁定在这里和各模块 build.gradle.kts，避免版本冲突。
plugins {
    id("com.android.application") version "8.7.3" apply false
    // 2.4.0 是 LiteRT-LM 0.18.1 的最低要求（metadata 2.4.0）；
    // 经官方兼容表确认：Kotlin 2.4 支持 Gradle 7.6.3–9.5.0 / AGP 8.5.2+，现有 8.9 + 8.7.3 无需改动
    id("org.jetbrains.kotlin.android") version "2.4.0" apply false
}

tasks.register("clean", Delete::class) {
    delete(rootProject.layout.buildDirectory)
}
