plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.local.touchassistant"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.local.touchassistant"
        minSdk = 31
        targetSdk = 35
        versionCode = 12
        versionName = "1.10"
    }

    /**
     * 固定签名：debug 和 release 都用仓库里的 keystore/release.jks。
     *
     * 以前只有 release 用这把钥匙，debug 走机器自己的 ~/.android/debug.keystore ——
     * 换一台机器、或者先装 debug 再装 release，就直接 INSTALL_FAILED_UPDATE_INCOMPATIBLE，
     * 等于"换个设备签名就变了"。现在两种构建同一把钥匙，证书指纹永远一样。
     */
    val ksFile = rootProject.file("keystore/release.jks")
    signingConfigs {
        if (ksFile.exists()) {
            create("release") {
                storeFile = ksFile
                storePassword = "touchassistant"
                keyAlias = "touchassistant"
                keyPassword = "touchassistant"
            }
        }
    }
    val fixedSigning = if (ksFile.exists()) signingConfigs.getByName("release") else null

    buildTypes {
        debug {
            // 同一把固定 key，调试包也能覆盖安装正式包
            if (fixedSigning != null) signingConfig = fixedSigning
        }
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            // 没有 keystore 就直接报错，别再偷偷退回机器私有 debug key
            signingConfig = fixedSigning ?: throw GradleException(
                "缺少 keystore/release.jks。固定签名是覆盖安装的前提，请把仓库里的 keystore 一起拷过来（build.command 首次运行也会生成一把新的）。"
            )
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    // SVG 图标导入：Android 没有原生 SVG 支持，用它把 SVG 渲染成位图
    implementation("com.caverock:androidsvg-aar:1.4")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // Shizuku：借 shell(uid 2000) 跑特权命令，做无障碍自愈和系统开关
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
