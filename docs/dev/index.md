---
title: Dev
nav_order: 7
---

# 开发文档

本章以 Core `f8d1a91`、Fabric 1.20.1 `a7a7fa2`、Web `da31737` 和 Window `4cefc96` 为源码基线。Core 主 jar 同时包含框架、`test.TestPage` 和演示入口注册表。三个后端在各自仓库适配同一份 Core，维护时要核对实际使用的 jar，单看版本号无法区分同版构建。

| 想弄清的问题 | 阅读入口 |
| --- | --- |
| 每帧重建组件后，页面如何记住之前的值？ | [上下文](context.md) → [身份与属性](identity.md) → [组件模型](component.md) |
| 一个控件怎样拿到尺寸，又怎样响应点击？ | [布局](layout.md) → [容器](containers.md) → [事件](event.md) → [控件组合](widgets.md) |
| 文本怎样换行和编辑？列表怎样滚动和按需构建？ | [文本](text.md) · [滚动](scroll.md) |
| 图像资源由谁加载？调色板和十六进制输入怎样共享颜色？ | [图像](image.md) · [颜色控件](color.md) |
| 页面是怎么被发现、打开和画出来的？ | [入口](entry.md) → [后端接口](backend.md) → [渲染](render.md) · [Fabric 实现](backend-fabric.md) |
| 怎样核对一项修改的实际效果？ | [测试与人工提测](testing.md) |
| 还有哪些测试、Bug 和功能需要跟进？ | [项目待办](backlog.md) |
| 哪些设计要在冻结前决定？Core 与后端怎样独立升级？ | [Beta 准入](beta.md) · [版本与发布](release.md) |
| 设置保存在哪里？Core 怎样发布给后端使用？ | [配置](config.md) · [发布](release.md) |
| 下载页列哪些产物？Forge 的 KFF 和 KLF 怎么选？ | [下载页与发行包](distribution.md) |

## 分层
```
        ┌──────────────────────────────────────────────┐
        │ 用户 DSL（context(DslContext) 函数）          │
        └──────────────────────────────────────────────┘
   dsl/ui        组件实现（Box/Row/Column/Text/…）
   dsl/decorator 行为装饰（clickable/background/…）
        ┌──────────────────────────────────────────────┐
        │ container   树与帧循环（DslRoot/DslScreen      │
        │             /DslDataStore/DslChild）         │
        │ component   组件契约（事件/对齐/元数据/导航）  │
        │ prop        属性生命周期与动画                 │
        │ identity    身份链                            │
        └──────────────────────────────────────────────┘
   math           Measure/Rect/Bound/Color/Transform/…
   text          文本与字形
   image         图像引用与绘制策略
        ┌──────────────────────────────────────────────┐
        │ backend     渲染后端抽象（无 Minecraft 依赖）  │
        │ entry       加载器入口与服务发现               │
        └──────────────────────────────────────────────┘
```
核心库通过接口访问宿主能力，公开签名不依赖 Minecraft 类型。同一个 Core jar 可供 Minecraft、浏览器和桌面窗口的后端使用。

## 一帧的完整流程
宿主每帧先将视口写入 `root.rect`，再提供渲染器、平台绘制参数和当前鼠标位置，调用 `root.component.render()`。

每个宿主持有自己的 `DslRoot`。根先把视口复制到已挂载的子节点，再逆序绘制。具有 Screen 工厂的根首次初始化子列表时，会创建承载已启用入口 Overlay 的 `Dsl Overlay` 屏幕。页面 DSL 声明的 `Overlay` 则在该页所属的 Screen 中构建。

单个 Screen 的一帧在 `DslScreen.render()` 中展开：

1. `DslDataStore.frame { … }` 推进帧号、记录帧起始时间；
2. `buildTree()` 重新执行用户 DSL，重建整棵树并完成布局；
3. `delegate.render()` 驱动后端绘制。

`buildTree()` 内部依次是：主树 → Overlay 层 → Tooltip/IME 层。Overlay 用循环构建，因为构建 Overlay 的过程可能产生新的 Overlay。Tooltip 层最终被**前插**到子节点列表头部，从而绘制在最上层。

各屏绘制返回后，根按鼠标位置寻找可高亮的组件，更新悬停身份和朗读内容。焦点、悬停和输入法预编辑状态属于这个根。屏幕内的提示可单独从鼠标位置查询。

每个 Screen 独立管理 [`local` 的生命周期](identity.md#local-的存活判据)。重新执行 `local { … }` 声明会刷新帧戳，仅读写先前取得的委托不会续期。构建中断时只清理本次新增的槽；构建或绘制失败时[暂停交互](event.md#交互暂停)。暂时卸载的页面不渲染，也不会因为其他页面换帧而清扫。示例 `TestScreenPage` 正是这样保留父页计数，子页通过闭包修改同一个计数，返回后仍可继续使用。

## 若干关键抉择
| 抉择 | 理由 |
| --- | --- |
| 用 Kotlin **上下文参数**而非编译器插件传递 DSL 上下文 | 不引入编译器插件依赖；每个函数只声明自己需要的能力 |
| 上下文对象**可变 + 保存/恢复**，而非每层新建 | 每帧都要遍历整棵树，避免逐层分配 |
| `scale` 以 NaN 初始化 | 误读时得到明确报错，而不是静默的 0 |
| 身份用 `DslId` 父链与声明位置 | 不同 lambda 声明通常可以自动区分。同一父级下反复执行同一声明时，条目若要各自保有状态或作为焦点目标，应传入稳定的条目 ID。这个版本按序收集子节点 |
| `local` 按帧戳存活 | 所属 Screen 完成构建后，帧末才清理未重新声明的条目 |
| `Modifier` 不可变链 | 调用方可以继续复用原修饰符。一次 `size` 或 `padding` 调用用一层委托同时覆写多个属性 |
| 内容节点按构建、横排、纵排、绘制的顺序推进 | 文本换行需要先知道可用宽度。延迟创建和现有惰性列表的差异见[布局顺序](layout.md#布局顺序) |
| 组件用**接口委托**组合行为 | 可以在不修改类的情况下"覆写" `final` 类的成员 |
| 每个 Root 拥有焦点、悬停、预编辑与 `session` 属性 | 挂在同一个 Root 的 Screen 共享这些状态。Web 基线中服务器的浏览器连接共用 `WebBackend.root` |
| 用 toolchain 21 编译，但**链接 JDK 8 的 API 面**（`-Xjdk-release=1.8`） | 库要在旧版 Minecraft 的 Java 8 运行时上加载；只设 `jvmTarget` 不会阻止误用 JDK 9+ 的 API——那种代码编译得过，到玩家那儿才 `NoSuchMethodError` |
| 公开面按**判据**定，而不是按仓库内引用数 | 保持 public 的理由只有：① 用户要实现/继承的公开类型的契约成员；② 出现在公开签名里；③ 公开原语的对称一半或配对操作；④ 正式文档（`docs/`，不含 `docs/dev/`）教用户调用；⑤ 公开扩展点必需的原材料。对用户自己实现的类型而言"仓库内零引用"是常态，所以引用数既不能证明该收窄、也不能证明该公开。向下还有两级：`internal`（本模块，测试也算消费者）与 `private`（仅本文件）；一个声明只有本文件在用就不该停在 `internal`。 |
| 运行期依赖全交给平台，库只声明**编译期**依赖 | 消费者能拿到的元数据只有发布出去的 POM/模块元数据。把这些依赖写成运行期依赖，等于在平台已经提供它们的前提下再塞一份，可能和平台内嵌的版本撞车；只写 `compileOnly` 又没如实说明公开签名需要它们。`compileOnlyApi` 因此按"公开签名里出现过没有"来分：出现过的（slf4j、coroutines、serialization-core）进消费者的编译类路径但不进运行期元数据，没出现过的（fastutil、serialization-json）只做编译期依赖 |

`PropertyLifeScope` 的构造与清理在模块内部。DSL 通过 `local`、`stable`、`session` 和 `static` 使用框架管理的作用域。逐帧清扫、关闭 Screen、关闭 Root 分别对应不同的生命周期，只有 `static` 跨 Root 共享。[身份与属性](identity.md)

## 决策记录
有些抉择值得单独展开——被否的备选、以及不明显的后果。它们写在 `adr/` 下，是开发文档而不是站点页面：

- [预览拒绝参数不全有默认值的页面](adr/0001-preview-parameterised-pages.md)
- [核心库只声明编译期依赖](adr/0002-compile-time-dependencies.md)
- [核心库不限定版本、加载器与环境](adr/0003-version-agnostic-core.md)
- [三角形列表并入 DslRootRenderer](adr/0004-mandatory-triangles.md)
- [窗口后端的 GUI scale 是连续值](adr/0005-fractional-window-scale.md)

## 模块地图
| 包 | 职责 |
| --- | --- |
| `context` | 上下文参数类型、`DslContext`、单位换算 |
| `identity` | `DslId` 身份链 |
| `prop` | 帧、Screen、Root 和进程作用域的属性，动画与属性组合子 |
| `component` | `DslComponent` 契约、对齐适配、事件契约、焦点导航 |
| `container` | `DslRoot`、`DslScreen`、`DslDataStore`、`DslChild`、`DslScope` |
| `dsl` | `DslFunction`、DSL 辅助函数与属性快捷方式 |
| `dsl/ui` | 内置组件 |
| `dsl/decorator` | 效果装饰器与事件装饰器 |
| `modifier` | `Modifier` 链 |
| `input` | 输入类型：`Key`、`KeyModifiers`、`MouseButton`、`PreeditInfo` |
| `math` | `Measure`、`Rect`/`Bound`、`Position`、`Color` |
| `math/rect` | `Rect`/`Bound` 及 `MutRect`/`MutBound`（可写视图）、`Int`/`Float`/`Double` 专用矩形 |
| `math/align` | `Alignable`、`Aligner`、`Alignment`、`OverlayAlign` |
| `math/animate` | `Interpolatable`、`Interpolator` |
| `math/transform` | `Transform` |
| `scroll` | 滚动模型与滚动操作：`Scroller`、`AutoScroll`、`ScrollConstraint` |
| `text` | 文本构建器、文本布局、字形、可编辑字符串、翻译 |
| `image` | `ImageHolder` 与绘制策略 |
| `backend` | 后端接口、渲染原语、线程调度 |
| `logger` | 全库共用的 slf4j 日志器 |
| `config` | 配置文件的读写工具，框架自身的配置也走这里 |
| `entry` | 加载器入口接口与入口发现 |
| `widget` | 高层包装控件（`Presets` 便捷函数、`Editors` 属性编辑控件、`Colors` 颜色编辑控件）：只用公开 API 写成，与 `dsl` 一样对用户暴露 |
| `test` | 内置演示页与调试叠层 |

## 后端
核心库只定义后端要满足的契约，具体平台实现不在这个仓库里。[后端接口](backend)讲这份契约本身与它的不变量；[Fabric 后端实现](backend-fabric)讲官方后端是怎么满足它的——包括为什么要动 Mixin、为什么需要访问扩大器、以及渲染状态模型带来的约束。
