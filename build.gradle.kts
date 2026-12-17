buildscript {
    configurations.classpath {
        // Ktor 3.5.0 Gradle 插件传递声明了动态区间 org.apache.commons:commons-lang3:[3.18.0,)，
        // 会导致配置缓存频繁失效并在离线或网络波动时解析失败；显式锁定为确定版本消除动态元数据查询。
        resolutionStrategy.eachDependency {
            if (requested.group == "org.apache.commons" && requested.name == "commons-lang3") {
                useVersion("3.22.0")
                because("避免 io.ktor.plugin 传递的 commons-lang3:[3.18.0,) 动态版本区间导致配置缓存失效或断网解析失败")
            }
        }
    }
}

plugins {
    // this is necessary to avoid the plugins to be loaded multiple times
    // in each subproject's classloader
    alias(libs.plugins.androidApplication) apply false
    alias(libs.plugins.androidMultiplatformLibrary) apply false
    alias(libs.plugins.composeMultiplatform) apply false
    alias(libs.plugins.composeCompiler) apply false
    alias(libs.plugins.kotlinJvm) apply false
    alias(libs.plugins.kotlinMultiplatform) apply false
    alias(libs.plugins.kotlinSerialization) apply false
    alias(libs.plugins.ktor) apply false
}
