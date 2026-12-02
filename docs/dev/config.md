---
title: 配置
nav_order: 17
parent: Dev
---

# 配置
框架需要一个能存放用户设置的地方，于是有了一套极小的配置文件读写工具：`saveConfig` / `loadConfig`。

## 为什么是"整个对象序列化"
调用方用 `@Serializable` 数据类声明设置的类型和默认值。序列化器负责字段与文件键名的映射，读写时直接传入或取回整个对象。

```kotlin
@Serializable
data class MyConfig(val volume: Int = 3, val order: List<String> = emptyList())

saveConfig("mymod/settings.json", MyConfig(volume = 5), configFormat)
val config = loadConfig("mymod/settings.json", configFormat) { MyConfig() }
```

## 格式是参数
读写函数接收调用方传入的 `StringFormat`。Core 的公开签名使用 `kotlinx-serialization-core`，构建将它列为 `compileOnlyApi`。框架自用的 `configFormat` 采用 JSON，开启 `prettyPrint` 和 `ignoreUnknownKeys`，实现还以 `compileOnly` 依赖 `kotlinx-serialization-json`。运行期由宿主提供相应库。[编译期依赖决策](adr/0002-compile-time-dependencies.md)

## 三条约定
- **写入**会先创建父目录，再将 UTF-8 内容写到同目录、由本次写入独占创建的临时文件。不支持原子移动时退回普通替换。并发写入各自提交完整文件。`IOException` 会记日志并尝试只清理本次创建的临时文件。编码对象时抛出的非 I/O 异常仍会向外传播。
- **读取**遇到文件不存在会直接调用默认值函数。文件存在但读取或解码抛出异常时，记录错误并调用默认值函数。
- **路径**：按名字存取的版本解析到 `dslMetadata.configDir`，框架自己的文件放在 `kotlinmcui/` 子目录里，避免和模组自己的配置混在一起。走的是**元数据**而不是后端本体，所以模组在初始化阶段就能读写配置——那时后端通常还构造不出来。

## 框架自己的用法
入口层把已启用的 Overlay 存到 `<configDir>/kotlinmcui/overlays.json`。`OverlayConfig` 是含 `enabled` 字段的对象，该字段保存有序的 `DslEntryService.id` 列表，最前面的条目在最上层。[入口](entry.md)
