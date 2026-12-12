---
title: Create a Project
nav_order: 1
parent: Start
---

# 创建项目

下面以 **Minecraft 1.20.1 / Fabric 客户端**为例。先创建使用 Kotlin 和 Loom 的 Fabric 工程。Core 和后端独立编号，但必须配套；其他 Minecraft 版本不要直接套用这组版本号。

## 编译依赖

在 `build.gradle.kts` 中加入：

```kotlin
repositories {
    maven("https://jitpack.io")
}

dependencies {
    implementation("com.github.2894638479:KotlinMCUI:v1.0.0-alpha.33")
    modImplementation("com.github.2894638479:KotlinMCUI-backend:v1.0.0-alpha.20-fabric-1.20.1")
}
```

以上只列 UI 相关坐标。保留项目本身的 Minecraft、映射、Fabric Loader、Fabric API 和 Fabric Language Kotlin 依赖。后端包含游戏类引用，由 Loom 重映射。固定两个完整的 tag，包括开头的 `v`；不要依赖分支快照或各自的最新版。

上面是已发布组合。配套开发版新增了 [Core 的外部开页入口](create-demo.md)。如果业务代码只调用 Core，不直接引用后端类，保留 `implementation(Core)`，后端可用 `modRuntimeOnly(backend)` 仅加入开发运行环境。游戏客户端仍须安装后端。不要将开发版 API 用在上面的 alpha.33 上。

## 客户端安装

- Minecraft 1.20.1、Java 17、Fabric Loader ≥ 0.19.5。
- Fabric API（1.20.1 版）、Fabric Language Kotlin ≥ `1.14.1+kotlin.2.4.20`。Mod Menu 可选。
- [Core 1.0.0-alpha.33](https://github.com/2894638479/KotlinMCUI/releases/tag/v1.0.0-alpha.33) 和 [后端 1.0.0-alpha.20+fabric+1.20.1](https://github.com/2894638479/KotlinMCUI-backend/releases/tag/v1.0.0-alpha.20-fabric-1.20.1)。各下载一个运行 jar，不要安装 `-sources.jar`。

在 `fabric.mod.json` 声明依赖时用模组 ID 和 **jar 内版本**，不是 Maven 的 tag 或文件名。Core 是 `kotlinmcui` / `1.0.0-alpha.33`，后端是 `kotlinmcuibackend` / `1.0.0-alpha.20`。后端要求精确的 Core 版本；旧版后端不能用来调用新版 API。

如果同一业务模组还要在专用服务端运行、只在客户端使用 UI，请把 UI 类和入口隔离在客户端，不要给整个通用模组添加服务端也必须满足的 UI 依赖。GUI 入口登记在 `src/main/resources/META-INF/kotlinmcui/entries`，例如 `com.example.SettingsPage client`。可选 UI 还需要在缺少依赖时避免加载引用 UI 类的代码。

## 非游戏环境

Core 的目标是 Java 8 字节码，使用时仍需要对应平台提供运行环境。游戏中 SLF4J 和 fastutil 来自 Minecraft，Kotlin、协程和序列化库由语言加载器提供。纯 JVM 测试须自行补足运行时依赖；不要把这些库重复打进游戏模组。
