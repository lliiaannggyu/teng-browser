// AGP 9 内置 Kotlin 默认 2.2.10；GeckoView 161 的 stdlib 是 2.4.x，
// 这里显式升级 KGP，避免 Kotlin metadata 版本不兼容。
buildscript {
    repositories {
        maven { url = uri("https://maven.aliyun.com/repository/central") }
        mavenCentral()
    }
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21")
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.compose.compiler) apply false
}
