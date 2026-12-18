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
}

// 开发态经 Gradle 运行（run / hotRun / runDaemon）统一启用系统代理，并自动注入 dev profile
// （隔离至 %LOCALAPPDATA%\Tagloom-dev 与 18743 端口），避免与本机正式安装的 MSI 版本冲突。
// 正式发行包不走 JavaExec，默认保持生产态（%LOCALAPPDATA%\Tagloom 与 18742 端口）。
tasks.withType<JavaExec>().configureEach {
    systemProperty("java.net.useSystemProxies", "true")
    systemProperty("tagloom.profile", "dev")
}

compose.desktop {
    application {
        mainClass = "com.oruke.tagloom.MainKt"

        // 代理选择器只在首次初始化时读取开关，开发启动和发行包都必须提前配置。
        jvmArgs += "-Djava.net.useSystemProxies=true"

        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "Tagloom"
            packageVersion = "1.0.0"
            description = "Local-first encrypted note workspace and Agent memory center"
            vendor = "Tagloom"
            modules(
                "java.desktop",
                "java.logging",
                "java.naming",
                "java.sql",
                "java.xml",
                "jdk.crypto.ec",
                "jdk.unsupported",
            )

            // 品牌图标（生成自 brand/logo-05-solid-a.svg，见 brand/README.md）
            val iconsRoot = project.file("desktop-icons")
            windows {
                iconFile.set(iconsRoot.resolve("icon-windows.ico"))
                menu = true
                menuGroup = "Tagloom"
                shortcut = true
                perUserInstall = true
                dirChooser = true
                // 固定 MSI UpgradeCode，确保后续新版本安装包可以平滑覆盖升级而非并存多份。
                upgradeUuid = "8d3e4c7a-6b1f-4f29-9c8a-2e5b7a1d4f90"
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
