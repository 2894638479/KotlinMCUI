---
title: 上下文
nav_order: 1
parent: Dev
---

# 上下文
用户书写的 UI 代码需要当前身份、子节点列表、缩放和主题色。KotlinMCUI 用 **Kotlin 上下文参数（context parameters）** 声明这些依赖，部分构建和执行上下文还标有 `@DslContextMarker`。

## 为什么不直接用一个接收者
如果所有 DSL 函数都写成 `DslContext.() -> Unit`，那么任何拿到上下文的函数都能读写全部状态，无法在类型上区分"这个函数只读缩放"与"这个函数会注册子节点"。

因此上下文被拆成一组**最小能力接口**：

| 接口 | 提供 | 典型使用者 |
| --- | --- | --- |
| `DslScaleContext` | `scale` | `scaled` 单位换算、子组件继承缩放 |
| `DslIdContext` | `identity` | 身份派生、属性作用域寻址 |
| `DslChildrenContext` | `children` | `collect` / `remove` |
| `DslDataStoreContext` | `dataStore` | 属性作用域、`root` 和 `screenTitle` |
| `DslColorContext` | `color` | `Color.mixed` 主题混色 |
| `DslPreventContext` | 阻止聚合 | `Modifier.align` 的参数 |
| `DslExecuteContext` | `dataStore` | 属性/动画初始化块、事件回调 |
| `DslTextBuilderContext` | 文本构建 | `emit` 等 |

身份、缩放、颜色和数据存储接口提供单能力工厂。例如 `DslIdContext(id)` 可以为一次属性声明提供寻址环境。子节点集合由正在构建的容器提供。

用 `context(...)` 声明的函数在调用点自动取得所需能力，调用者只需要身处一个提供了这些能力的词法范围内。

## 单一可变上下文对象
`DslContext` 是 `open class`，实现上面若干能力接口。它**不是**不可变的值对象，而是一个被反复复用的可变槽位容器：

| 槽位 | 初值 | 含义 |
| --- | --- | --- |
| `_identity` | 未设置 | 当前节点身份 |
| `_children` | 未设置 | 当前可注册子节点的集合 |
| `_scale` | `Double.NaN` | 当前缩放 |
| `_color` | `Color.WHITE` | 当前主题色 |
| `_overlays` | 未设置 | 当前 Overlay 收集槽 |

进入一个作用域时保存旧值、写入新值；离开时在 `finally` 中恢复。这一保存/恢复对由 `withField` 统一实现，对外暴露成 `withIdentity` / `withChildren` / `withScale` / `withColor` / `withOverlays`。

`DslScreen.build` 每次创建一个构建上下文。普通容器复用这一对象，嵌套作用域只替换相应槽位，避免为每层分配新上下文。离开作用域后槽位恢复，后来执行的事件回调需要在构建时捕获所需值或属性引用。

### 未设置的槽位必须报错
"没有当前缩放"和"缩放是 0"是完全不同的两件事。`_scale` 用 `NaN` 初始化，读取时校验：

- 未设置的身份 → `undefined identity`
- 未设置的子节点集合 → `undefined children`
- 未设置或为 NaN 的缩放 → `undefined scale`
- 未设置的 Overlay 槽 → `undefined overlays`

`DslScreen` 在创建布局委托时使用尺度 0，实际构建时从 `DslDataStore.scale` 读取 `renderer.guiScale`，没有渲染器时回退到 1.0。`withScale` 临时替换局部尺度，退出时恢复。本版本只拒绝 NaN；它自身不变换已有几何坐标。

## 线程约束
UI 构建状态只在创建它的那个线程上有效。`DslContext` 在构造时记录 `Thread.currentThread()`，读取可变槽位或进入 `withField` 时会核对线程。固定的 `dataStore` 引用随上下文创建。

同一上下文的作用域保存与恢复必须在同一线程执行。后台任务准备数据后，把要给界面使用的结果交回所属 Root 的会话线程。见[协程](../basic/coroutines)。

## 单位
`scale` 是"用户界面缩放"，与 Minecraft 的 GUI Scale 同源。DSL 里的尺寸有两种写法：

- `N.px`：当前输出的坐标单位，不随 DSL 缩放变化
- `N.scaled`：等于 `px * ctx.scale`，随缩放变化

`scaled` 是对 `Double` / `Float` / `Int` 的扩展属性，需要 `DslScaleContext`。反向换算由 `Measure.unscaled` 提供。

默认文本尺寸常用 `9.scaled`。需要按字宽对齐时，使用当前字体的度量结果。

## `DslFunction`
```kotlin
typealias DslFunction = context(DslContext) () -> Unit
```
页面和普通容器的内容块使用这个类型。可通过命名上下文参数，或 `dsl` 包的 `identity`、`local`、`stable`、`session`、`static` 等扩展访问构建环境。

`dsl/DslFunctions.kt` 提供常用动作：

| 函数 | 作用 |
| --- | --- |
| `newChildId(id)` | 以当前身份为前缀派生一个子身份 |
| `withId(obj) { }` | 在当前身份下追加一段并执行 |
| `withScale(scale) { }` | 局部改变缩放 |
| `withColor(color) { }` | 局部改变主题色 |
| `Iterable.forEachWithId { }` | 遍历并给每个元素一个基于元素本身的身份 |
| `collect(component)` / `remove(child)` | 手动增删子节点 |
| `translate(string, vararg args)` | 通过进程发布的 `dslUtils` 取翻译，缺失时回退为原文 |
| `showScreen(title, function)` | 通过执行上下文所属 Root 的工厂创建并展示 Screen |
| `closeScreen()` | 向宿主请求关闭所属 Screen，宿主可拒绝 |
| `localImage(file)` / `remoteImage(url)` / `imageResource(location, w, h)` | 构造图像引用 |

`DslExecuteContext` 向属性初始化与内建事件回调提供 `DslDataStore`。点击可以修改已捕获的属性，下一帧由同一身份的声明取回新值。开关页面应在输入回调等帧外时机执行，不要在属性初始化器中切换正在构建的树。`closeScreen()` 只发出请求，能否返回由[宿主判断](backend.md#页面关闭)。

## 颜色作用域
主题色是构建期概念。组件在自己的构造表达式里读取 `Color.WHITE.mixed` 把它**立刻求解成一个普通 `Color` 值**并保存；渲染阶段不再做任何颜色运算。所以颜色不是响应式的——`withColor` 换色只影响当帧新建的组件树，而树本来就每帧重建，因此实际表现仍然是即时生效。

`mixedWith` 是逐通道相乘（`a*b/255`），所以：

- `Color.WHITE.mixed` 等于当前主题色本身（白色是乘法单位元）；
- `withColor(Color.RED.mixed) { }` 是把红色**混入**当前主题色，得到偏红的色调；
- `withColor(Color.RED) { }` 则是**绝对设色**，与之前的作用域无关。

混色刻意放在调用点完成，框架不做隐式的事后处理。作用域在离开 `withColor` 的那一行就被恢复，不会污染后续代码。

### 作用域如何穿过延迟构建的容器
容器是延迟构建的：`Box{}` 在被书写时只创建组件，它的 body 要等到自己的 `build()` 阶段才执行，Overlay 的 body 更是排在单独的构建阶段。此时调用者的颜色作用域早已离开。

因此普通容器在创建时记录声明处的主题色、身份和尺度。`DslScopeImpl.build` 恢复颜色，`DslChild.Group.buildThis` 安装该节点的身份、尺度和子节点集合，再执行 body。Overlay 的收集槽由 Screen 为当前批次提供。

```kotlin
withColor(Color.RED) {
    Box { Button {} }   // Button 同样在红色作用域里构建
}
```

这里 Button 构建时仍读取红色。
