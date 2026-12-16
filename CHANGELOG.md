# Changelog

## v1.0.0-alpha.35.1

First SPI 35 Alpha. Install Core with **one matching client backend**. The supported pairs are:

| Minecraft | Loader | Kotlin provider |
| --- | --- | --- |
| 1.20.1 | Fabric | Fabric Language Kotlin |
| 1.20.1 | Forge | Kotlin for Forge |
| 1.21.1 | NeoForge | Kotlin for Forge |
| 26.2 | Fabric | Fabric Language Kotlin |

Fabric also requires Fabric API. Replace both jars when upgrading from the previous numbering scheme. Within Alpha SPI 35, revisions are independent. SPI compatibility does not guarantee every mod's use of the Core API. Fixes slider travel, tiled images, scroll alignment and inline IME composition over a reversed selection.

首个 SPI 35 Alpha。只支持上表四个客户端组合，请安装 Core、一个匹配的后端和对应的 Kotlin 运行库。Fabric 还需要 Fabric API。首次升级须同时更换 Core 和对应后端，之后可在同代独立更新。修复滑块、平铺、滚动及反向选区的行内输入法预编辑问题。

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
