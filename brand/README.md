# Tagloom 品牌 Logo 设计规范与交付文档

本文档记录「Tagloom」应用当前正式定稿的品牌 Logo（**v6 Interlace Knot · 黑曜靛蓝几何编织结**，`brand/logo-06-interlace.svg`）以及各平台图标资产的规范说明。

---

## 品牌理念与视觉语言

- **名称释义**：Tagloom = Tag（标签）+ Loom（织机），象征将分散的笔记、标签与双链编织为有序的知识网络。
- **定稿图形（`brand/logo-06-interlace.svg`）**：
  - **形态**：45° 旋转的「双带正交交织结（Interlace Knot）」，一白一靛蓝两条封闭胶囊环在四个交点上下交替穿插，以真实 SVG `<mask>` 切口呈现无缝立体编织结构。
  - **底色体系**：黑曜靛蓝深色底座（`#1F213B` → `#121426` → `#0A0B14`）叠加强克制左上角靛蓝柔光与 14px 顶部高光描边，在浅色与深色系统任务栏/桌面均保持清晰外轮廓。
  - **品牌主色**：纯白（`#FFFFFF`）+ 钴靛蓝渐变（`#A5B4FC` → `#6366F1`），与应用内 Cobalt-Indigo 强调色（浅色 `#4F46E5` / 深色 `#818CF8`）严格统一。

---

## 全平台已导出图标资产清单

| 平台 / 用途 | 目标文件 | 规格 |
| --- | --- | --- |
| 品牌矢量母版 | `brand/logo-06-interlace.svg` | 1024×1024 SVG |
| 跨平台 Compose UI / 窗口图标 | `app/shared/src/commonMain/composeResources/drawable/app_logo.png` | 512×512 RGBA PNG |
| Windows 系统托盘图标 | `app/desktopApp/src/main/resources/tray-logo.png` | 256×256 RGBA PNG |
| Windows 安装包 / 可执行图标 | `app/desktopApp/desktop-icons/icon-windows.ico` | 多分辨率 ICO（256/128/64/48/32/24/16 独立矢量光栅化） |
| macOS 安装包图标 | `app/desktopApp/desktop-icons/icon-mac.icns` | Apple ICNS（84% 标准安全区内缩，16px–1024px 全套 PNG 块） |
| Linux 桌面图标 | `app/desktopApp/desktop-icons/icon-linux.png` | 512×512 RGBA PNG |
| iOS AppIcon | `app/iosApp/iosApp/Assets.xcassets/AppIcon.appiconset/app-icon-1024.png` | 1024×1024 RGB 不透明满铺 PNG（由系统自动裁切圆角） |
| Android Adaptive Icon | `app/androidApp/src/main/res/drawable/ic_launcher_background.xml` + `drawable-nodpi/ic_launcher_foreground.png` | 黑曜靛蓝矢量渐变背景 + 432×432 安全区居中透明前景 |
| Android 传统密度图标 | `app/androidApp/src/main/res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher{,_round}.png` | 48 / 72 / 96 / 144 / 192 RGBA PNG（圆角方形 + 圆形） |
