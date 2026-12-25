# Changelog

## v1.0.0-alpha.35.1

First SPI 35 Alpha. Install Core with **one matching backend** on the client or dedicated server that needs it. A bundle already includes both. Do not install both a bundle and the separate jars.

| Minecraft | Loader | In-game UI / 游戏内界面 | Headless / 无界面 |
| --- | --- | --- | --- |
| 1.20.1, 26.2 | Fabric | FLK + Fabric API | FLK |
| 1.20.1 | Forge | KFF 4.12.0 **or** KLF + Preloading Tricks | KLF + Preloading Tricks |
| 1.21.1 | NeoForge | KFF 5.12.0 | Bundled runtime / 已含运行库 |

Tested / 实测：FLK = Fabric Language Kotlin 1.14.1+kotlin.2.4.20; KFF = Kotlin for Forge; KLF = KotlinLangForge 2.15.0 with Preloading Tricks 4.0.1.

The in-game UI backend is client-only. Headless runs independently on either side without an in-game UI. A client-only mod does not require installing KotlinMCUI on the server. [Fabric, NeoForge, Forge KFF](https://github.com/2894638479/KotlinMCUI-backend/releases/tag/v1.0.0-alpha.35.1-bundles) · [Forge KLF](https://github.com/2894638479/KotlinMCUI-backend/releases/tag/v1.0.0-alpha.35.1-bundles-forge-klf)

Replace both jars when upgrading from the previous numbering scheme. Within Alpha SPI 35, revisions are independent. SPI compatibility does not guarantee every mod's use of the Core API. Fixes slider travel, tiled images, scroll alignment and inline IME composition over a reversed selection.

首个 SPI 35 Alpha。只在需要的端安装 Core、一个匹配的后端和相应前置。整合包已含 Core 与后端。游戏内图形后端只用于客户端；Headless 可在客户端或专服独立运行，不提供游戏内界面。仅客户端使用 UI 时无需在专服安装。首次升级须同时更换 Core 和对应后端，之后可在同代独立更新。修复滑块、平铺、滚动及反向选区的行内输入法预编辑问题。

## v1.0.0-alpha.34

For Fabric 1.20.1 use KotlinMCUI-backend `1.0.0-alpha.21+fabric+1.20.1`. Upgrade both jars together. Other Minecraft versions should keep their existing pair.

Core now exposes `io.github.u2894638479.kotlinmcui.dsl.createScreen`. Mods can compile against Core alone and use the backend at runtime. Create a screen on the client thread after game startup; call `.show()` to display it or return `.screen as Screen` to Mod Menu.

本版与 Fabric 1.20.1 后端 alpha.21 配套。使用新入口的 Mod 无需引用后端类，开发环境可将后端依赖改为 `modRuntimeOnly`。游戏客户端仍需安装后端、Fabric API 和 Fabric Language Kotlin。

- 按键等游戏回调可用 `createScreen("Settings") { SettingsPage() }.show()` 直接开页，也可只创建并交出原生页面。
- 请在游戏就绪后调用，不要在模组初始化或入口 `launch()` 期间调用。宿主不可用时会明确报错。
- 原有 DSL 内部的 `showScreen()` 仍在调用页所属的 Root 打开子页，返回与资源清理规则不变。

## v1.0.0-alpha.33

**Breaking changes since alpha.32.** For Minecraft, use Fabric 1.20.1 with KotlinMCUI-backend 1.0.0-alpha.20+fabric+1.20.1, Fabric API and Fabric Language Kotlin. Do not mix this Core with older backends. Other Minecraft targets should stay on their previous pair until a matching backend is available.

本版首批配套 Fabric 1.20.1 客户端后端 `1.0.0-alpha.20+fabric+1.20.1`。请同时更新 Core 和后端，并安装 Fabric API 与 Fabric Language Kotlin。其他游戏版本请保留原配套组合。使用旧接口的 mod 需要迁移后再升级。

- 后端接口从全局 `DslBackend` 拆分为平台服务和各自持有的 `DslRoot`。页面、焦点和会话状态归对应的 Root。
- 懒列表按需构建条目，修复反向滚动、布局顺序和浮层收集问题。
- 修复页面关闭与资源清理；构建中断保留已有局部状态，不再向失败的组件树分发输入。

入口迁移：

- `DslEntryClient` / `DslEntryServer` / `DslEntryCommon` 合并为一个 `DslEntryService`（`initialize()` / `launch()`）；
- 一个入口在哪些环境加载，写在 `META-INF/kotlinmcui/entries` 里，**在加载类之前过滤**，因此声明为 `server` 的类在客户端里连类都不会被加载；
- `Environment.COMMON` / `NONE` 统一为 `STANDALONE`（没有游戏端，但不等于不加载入口）；
- 将 `DslEntryGui.content()` 改为 `gui()`；浮层仍实现 `DslEntryOverlay.overlay()`；
- 两个 Overlay 声明同一个 id 时先声明者胜，后者作为坏条目显示在配置页；
- `launch()` 仍然由 `DslRuntime.launch()` 显式触发，幂等，平台未发布时抛错。
