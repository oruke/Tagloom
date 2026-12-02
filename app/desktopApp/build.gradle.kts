import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

dependencies {
    implementation(projects.app.shared)
    implementation(projects.app.automation)
    implementation(libs.kotlinx.coroutinesCore)
    implementation(libs.kotlinx.serializationJson)
    implementation(libs.ktor.serverCore)
    implementation(libs.ktor.clientCore)
    implementation(libs.ktor.clientCio)

    implementation(compose.desktop.currentOs)
    implementation(libs.compose.components.resources)

    testImplementation(libs.kotlin.testJunit)
    testImplementation(libs.ktor.clientCio)
}

// 独立无头常驻守护进程启动任务：.\gradlew.bat :app:desktopApp:runDaemon
tasks.register<JavaExec>("runDaemon") {
    group = "application"
    description = "Runs the headless tagloom-daemon workspace host and Streamable HTTP MCP server."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("com.oruke.tagloom.daemon.TagloomDaemonMainKt")
    systemProperty("java.net.useSystemProxies", "true")
}

// Hot Reload 独立使用 JavaExec 启动，不继承发行包参数，必须在 JDK 初始化前启用代理。
tasks.withType<JavaExec>().configureEach {
    systemProperty("java.net.useSystemProxies", "true")
}

compose.desktop {
    application {
        mainClass = "com.oruke.tagloom.MainKt"

        // 代理选择器只在首次初始化时读取开关，开发启动和发行包都必须提前配置。
        jvmArgs += "-Djava.net.useSystemProxies=true"

        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "com.oruke.tagloom"
            packageVersion = "1.0.0"
            modules("java.desktop", "java.logging", "java.naming", "java.sql", "java.xml")

            // 品牌图标（生成自 brand/logo-05-solid-a.svg，见 brand/README.md）
            val iconsRoot = project.file("desktop-icons")
            windows {
                iconFile.set(iconsRoot.resolve("icon-windows.ico"))
            }
            linux {
                iconFile.set(iconsRoot.resolve("icon-linux.png"))
            }
            macOS {
                iconFile.set(iconsRoot.resolve("icon-mac.icns"))
            }
        }
    }
}
