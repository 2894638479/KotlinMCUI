---
title: 下载页与发行包
nav_order: 29
parent: Dev
---

# 下载页与发行包

开发者已确认下载页同时提供 **单 Core** 和 **Core + 指定后端**。同一游戏版本有 Kotlin for Forge（KFF）和 KotlinLangForge（KLF）两种构建时，两种都列在下载页，由玩家按整合包使用的 Kotlin 提供者选择。组合包的打包与安装验证由 F-014 跟进。现有分开发行的版本继续按对应版本的说明安装。[现行安装说明](../start/create-project.md) · [项目待办](backlog.md)

## 下载页怎么选

| 下载项 | 适用场景 | 页面需要写清的内容 |
| --- | --- | --- |
| 单 Core | 开发 mod、适配后端，或已有匹配后端并需要单独取得 Core 的人 | Core 版本。用于 Minecraft 时仍需要匹配的后端。 |
| Core + 指定后端 | 在指定环境下运行使用 KotlinMCUI 的 mod | 一个文件包含配对的 Core 和后端。列出两者版本、目标环境及外部前置。Minecraft 产物还列出加载器、游戏版本和用途（游戏内界面或 headless）。 |

下表以 Forge 1.20.1 游戏内界面为例，展示同组的两个下载项。组合包发布后，每一项链接到对应的发行文件。

| 组合包 | 此构建需要的 Kotlin 提供者 |
| --- | --- |
| Core + Forge 1.20.1 客户端后端 · KFF | Kotlin for Forge |
| Core + Forge 1.20.1 客户端后端 · KLF | KotlinLangForge |

玩家选择与整合包的语言提供者相符的一项。Fabric 或 NeoForge 按各自游戏版本实际提供的构建列出。例如，按当前 Fabric 1.20.1 客户端源码打包，外部前置为 Fabric API 和 Fabric Language Kotlin，Mod Menu 为可选项。最终以该发行版本为准。[后端分支与依赖](../backend/overview.md)

Headless 单列用途和适用版本，供需要在无界面环境运行入口的用户选择。各组合包实际发布并在目标环境验证后再提供下载链接。目前 NeoForge 1.21.1 的 headless 成品仍待专用服务端实跑（V-004）。[Headless 的用途](../backend/headless.md) · [项目待办](backlog.md)

## 组合包如何交付

Fabric、Forge 1.20.1 和 NeoForge 的候选做法是在后端发行 jar 中嵌入配套的 Core，保留原包名及 `kotlinmcui`、`kotlinmcuibackend` 两个 mod ID。消费 mod 可以继续声明对 Core 的版本要求。Fabric 可用 Loom 的 `include`，Forge 1.20.1 和 NeoForge 可用各自的 Jar-in-Jar。旧 Forge 需要按目标版本另行验证打包方式和加载器能识别的 mod ID。两个消费 mod 要求互不兼容的 alpha 时如何处理，另在 F-013 决定。[Fabric Loom](https://docs.fabricmc.net/develop/loom/) · [Forge Jar-in-Jar](https://docs.minecraftforge.net/en/fg-6.x/dependencies/jarinjar/) · [NeoForge Jar-in-Jar](https://docs.neoforged.net/toolchain/docs/plugins/mdg/#jar-in-jar)

业务 mod 的发行页应能引导启动器选中适用的 KotlinMCUI 产物。组合包的发行页标明已含 Core，并列出仍需下载的外部前置。核对 Modrinth 和 CurseForge 依赖时以最终 jar 为准，尤其要检查 KFF、KLF 各自指向的提供者。已发现的发行声明问题见 G-021、G-022。[项目待办](backlog.md)

## 怎样验收

- **手动安装时**，在干净实例选择与游戏、加载器和用途匹配的一项，按页面说明装入组合包和外部前置，打开业务 mod 的页面。玩家只需选择一个 KotlinMCUI 文件。
- **启动器安装时**，从业务 mod 的安装入口开始，核对最终选中的组合包和 Kotlin 提供者，以及启动器是否又单独下载了一份 Core。Forge 1.20.1 的 KFF、KLF 分开核对。
- 加入第二个兼容的消费 mod，分别打开两个页面，确认共用一份 Core 和后端。验证 headless 产物时从打包后的 jar 启动专用服务端，检查服务端入口执行和世界启动。
