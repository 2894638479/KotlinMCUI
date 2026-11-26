# 核心库只声明编译期依赖

Core 在公开签名里使用 slf4j、coroutines 和 serialization-core，将这三项列为 `compileOnlyApi`，让消费者能编译这些签名。实现内部使用的 fastutil、serialization-json 和预览用的 kotlin-reflect 列为 `compileOnly`。实际运行需要的库由宿主提供，避免和平台内嵌版本重复加载。[后端移植清单](../../backend/porting.md)

## 被否的备选

- **`implementation`**（原行为）：依赖进消费者的运行期类路径。Fabric 上会与 Fabric Language Kotlin 内嵌的 coroutines/serialization 各存一份，而 slf4j 与 fastutil 本来就是 Minecraft 自带的。
- **`api`**：Kotlin 插件本来就提供这个配置，但它在塞进编译类路径的同时也塞进运行期元数据，等于退回上一条。
- **把库打进 jar（fat jar 或 shadow）**：消费者永远拿到两份，而且核心 jar 的字节会随依赖版本变化。

## 后果

- 在纯 JVM 环境中运行相关路径，也要提供相应依赖。Core 测试源码集通过 `testImplementation` 补上编译期依赖，用来执行日志、属性协程、配置与预览解析等用例。
- 编译版本钉在**平台地板**（Minecraft 1.20.1 带的 slf4j 2.0.1 与 fastutil 8.5.9）。编译面取"声称支持的最旧运行期"，才不会用上玩家那儿根本没有的 API。
- 换一个加载器时首先要回答"这些库由谁提供"，这是移植清单的第一项，而不是等运行期抛 `NoClassDefFoundError` 再查。
