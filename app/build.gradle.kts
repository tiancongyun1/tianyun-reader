import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.tianyun.reader"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.tianyun.reader"
        minSdk = 26          // Android 8.0
        targetSdk = 35       // 阶段 5 再升 36 并回归验证
        versionCode = 8
        versionName = "0.5.0-stage5-4b"
        resourceConfigurations += listOf("zh", "en")
        // 只打包手机常用的两个 ABI，推理库的 so 体积能省一半
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // onnx 模型不要压缩：压缩后每次加载都要先解压到内存，启动朗读会明显变慢
    androidResources {
        noCompress += listOf("onnx")
    }

    packaging {
        jniLibs { useLegacyPackaging = false }
    }
}

// Kotlin 2.4 起旧的 kotlinOptions.jvmTarget 是编译错误，必须迁移到 compilerOptions DSL
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    // 书城：解析 Legado 书源的 CSS 规则 / OPDS 页面（纯 Java，约 300KB）
    implementation("org.jsoup:jsoup:1.17.2")
    // 音色库：解压 AIShell3 语音包（tar.bz2），纯 Java
    implementation("org.apache.commons:commons-compress:1.26.2")
    // 端侧 LLM：Qwen3-1.7B INT4（模型不进 APK，按需下载）
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.18.1")

    // 本地没有这个 jar 时跳过，避免本机（无 CI 下载步骤）配置阶段就失败
    val sherpaJar = file("libs/sherpa-onnx.jar")
    if (sherpaJar.exists()) {
        implementation(files(sherpaJar))
    }
}
