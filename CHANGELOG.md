# Changelog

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
