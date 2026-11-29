import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    // CN Wear Overlay：给小米 / OPPO / 华为手表补上 Wear Compose 的表冠触觉常量，
    // 并注入缺失的 com.google.wear.input.WearHapticFeedbackConstants 桩类，
    // 避免没有 Google 私有库的设备上转表冠时 ClassNotFoundException 闪退。
    // 有 Google Wear SDK 的设备（如三星）运行时自动不介入。
    id("cc.star0.wear.lib.cnwearoverlay") version "1.2.4"
}

// 目标 ABI：默认 armeabi-v7a（真机手表 SM-R920）；调试模拟器时用 -Pabi=x86_64
val targetAbi: String = (project.findProperty("abi") as String?) ?: "armeabi-v7a"

// 包名后缀：-PappIdSuffix=.ktest 可出一个与正式包并存、数据互不影响的测试版
val appIdSuffix: String = (project.findProperty("appIdSuffix") as String?) ?: ""

/**
 * Release 签名信息：从根目录 keystore.properties 读取（不进版本库），
 * 也支持命令行 -PksFile / -PksAlias / -PksPass / -PksKeyPass 覆盖。
 * 文件不存在时退回 debug 签名，保证 assembleRelease 永远能出包（仅用于自测）。
 */
val ksProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    // 用 UTF-8 读：密钥路径里可能含中文（Properties.load(InputStream) 默认按 ISO-8859-1 会乱码）
    if (f.exists()) f.reader(Charsets.UTF_8).use { load(it) }
}

fun prop(key: String, arg: String): String? =
    (project.findProperty(arg) as String?)?.takeIf { it.isNotBlank() }
        ?: ksProps.getProperty(key)?.takeIf { it.isNotBlank() }

val ksFile = prop("storeFile", "ksFile")
val ksAlias = prop("keyAlias", "ksAlias")
val ksPass = prop("storePassword", "ksPass")
val ksKeyPass = prop("keyPassword", "ksKeyPass") ?: ksPass
val hasReleaseKey = !ksFile.isNullOrBlank() && !ksAlias.isNullOrBlank() && !ksPass.isNullOrBlank()

android {
    namespace = "com.tengwear.browser"

    compileSdk {
        // GeckoView 161 要求 API 37.2
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.tengwear.browser$appIdSuffix"
        // Wear OS 独立应用：API 30 起可直接联网，不依赖手机。
        minSdk = 30
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        // 单架构发布，缩小 APK（真机手表 SM-R920 为 armeabi-v7a）
        ndk {
            abiFilters += targetAbi
        }
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = file(ksFile!!)
                storePassword = ksPass
                keyAlias = ksAlias
                keyPassword = ksKeyPass
                // minSdk 30（Android 11）只认 v2+ 签名，v1 无需开启
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            // 开发期保留调试信息，关闭优化以便快速迭代。
            optimization {
                enable = false
            }
        }
        release {
            // R8：代码压缩 + 混淆 + 资源压缩，一次打开。
            optimization {
                enable = true
            }
            // 兼容 AGP 9.2 之前的 DSL，确保资源压缩一定开启。
            isMinifyEnabled = true
            isShrinkResources = true
            // 没配密钥时退回 debug 签名，只用于本机自测（不能分发）
            signingConfig = if (hasReleaseKey) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    // Wear OS 系统库（模板自带，保持手表属性）。
    useLibrary("wear-sdk")

    /**
     * 内核（Gecko 原生库，约 133MB）不打进主包，改由独立「内核包」在设置里导入。
     *
     * 只保留 841KB 的 libmozglue.so：它让包仍然带 armeabi-v7a 的 primaryCpuAbi，
     * 系统才会给应用分配 nativeLibraryDir，导入内核 split 后 .so 也才会被解到那里。
     * 其余 .so 全部交给内核包，主包体因此从 196MB 降到 60MB 上下，且只改 UI 时
     * 重新安装主包即可，不需要再传 133MB 的引擎。
     *
     * assets/omni.ja（Gecko 的 JS/XUL 资源包，14.8MB）也一起挪进内核包，
     * 运行时用 -greomni 指向 split 的路径（见 KernelPack.splitApkPath / initGecko）。
     */
    packaging {
        resources {
            excludes += listOf("assets/omni.ja")
        }
        jniLibs {
            // split 里的 .so 需要被解包到应用目录，legacy 模式（extractNativeLibs=true）最稳
            useLegacyPackaging = true
            excludes += listOf(
                "**/libxul.so",
                "**/libgkcodecs.so",
                "**/libcrashtools.so",
                "**/libGLESv2_angle.so",
                "**/libcrashhelper.so",
                "**/libnss3.so",
                "**/libmozavcodec.so",
                "**/libfreebl3.so",
                "**/libmozavutil.so",
                "**/libsoftokn3.so",
                "**/liblgpllibs.so",
                "**/libclearkey.so",
                "**/libEGL_angle.so",
                "**/libplugin-container.so"
            )
        }
    }

    /**
     * assets 的排除不走 packaging.resources.excludes（那只作用于 Java 资源），
     * 必须交给 aapt2 的 --ignore-assets：omni.ja 已经挪进内核包，
     * 主包里再留一份等于白占 15MB，而且会盖掉 -greomni 的意图。
     */
    androidResources {
        ignoreAssetsPatterns.add("omni.ja")
    }

    // Wear Compose Material 3 Expressive：圆表专属组件与贴边形状。
    buildFeatures {
        compose = true
    }
}

dependencies {
    // 真正的浏览器引擎：Firefox 同款 Gecko 161，按目标 ABI 选择变体（避免三架构包体过大）。
    implementation("org.mozilla.geckoview:geckoview-${targetAbi}:161.0.20261118180411")

    // Material 3 Expressive（M3E）：Wear OS 官方圆表设计系统。
    implementation("androidx.wear.compose:compose-material3:1.7.2")
    implementation("androidx.wear.compose:compose-foundation:1.7.2")
    implementation("androidx.compose.material3:material3:1.5.0")
    implementation("androidx.compose.material:material-icons-core:1.7.8")
    implementation("androidx.activity:activity-compose:1.13.0")
}
