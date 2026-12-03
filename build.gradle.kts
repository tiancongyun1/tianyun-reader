// 顶层构建文件：只声明插件版本，不应用。
// 所有版本集中锁定在这里和各模块 build.gradle.kts，避免版本冲突。
plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
}

tasks.register("clean", Delete::class) {
    delete(rootProject.layout.buildDirectory)
}
