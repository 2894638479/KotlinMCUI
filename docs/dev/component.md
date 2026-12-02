---
title: 组件模型
nav_order: 3
parent: Dev
---

# 组件模型
一个组件要同时回答四类问题：**它长什么样**（尺寸与修饰）、**它怎么排布子节点**、**它怎么响应输入**、**它在无障碍与 IME 里扮演什么角色**。KotlinMCUI 把这四类问题拆成若干接口，全部有默认实现，再由一个总接口聚合起来。

## 契约分解
| 接口 | 回答的问题 | 关键成员 |
| --- | --- | --- |
| `DslComponentMetadata` | 元数据与无障碍 | `modifier`、`transform`、`instance`、`focusable`、`tooltip`、`narration`、`narratable`、`highlightable`、`preeditArea`、`selfRenderPreedit` |
| `DslComponentAlign` | 测量与对齐适配 | `rect`、`contentMinWidth/Height`、`alignableHorizontal/Vertical` |
| `DslComponentNavigator` | 焦点导航 | `viewHorizontal`、`viewVertical`、`viewSequential` |
| `DslComponentEvent` | 输入事件 | `render`、`keyDown/Up`、`mouseDown/Up/Move`、`mouseScroll*`、`charTyped`、`dropFiles`、`testHit` |
| `DslComponentGlobalEvent` | 全局状态变更 | `globalFocusChanged`、`globalHoverChanged`、`globalPreedit` |
| `DslComponent` | 之上全部 + `build` / `layoutHorizontal` / `layoutVertical` | |

`DslComponent` 同时继承 `DslIdContext` 与 `DslScaleContext`，所以任何组件天然知道自己是谁、自己的缩放是多少。

默认值的取舍值得留意：`highlightable` 的默认实现读的是 **`instance.focusable`** 而不是 `this.focusable`。原因是装饰器链——外层装饰器希望"内层声明了可获得焦点，我就能高亮"，而 `this` 只是链上的一层。同理 `testHit` 用 `instance.rect`、`contentMinWidth` 用 `instance.modifier`。整套默认实现都锚定 `instance`，这是布局、命中、高亮三者能保持一致的前提。

## 装饰器：用接口委托组合行为
框架没有"属性插槽"或"效果列表"，行为通过**替换子节点槽位里的实例**来叠加：

```kotlin
fun DslChild.background(color: Color? = null) = change {
    val c = color ?: Color.WHITE.mixed
    object : DslComponent by it { /* 覆写若干成员 */ }
}
```

`change` 不插入新节点，只是把当前组件换成它的一个包装。因此 `children.size` 不变，身份、索引、`rect` 全部沿用——装饰是"隐身"的。

### `instance` 自引用
所有层都委托到**同一个** `instance` 字段（委托到最内层实现里的那个字段）。`attachInstance()` 只在最外层调用一次，写入的就是最外层装饰器。于是链上任何一层读 `instance` 都得到最外层对象。

```
最外层装饰器  ← instance 指向这里
   └─ 内层装饰器
        └─ 原始组件（持有 instance 字段）
```

这解决了一个具体问题：外层装饰器想知道"最终这个组件能不能获得焦点"，但它看不到更内层装饰器的覆写；读 `instance.focusable` 就能拿到最终答案。

### 硬性规则
- **不要覆写 `instance`、`identity`、`scale`**。它们描述的是整条链，不是当前层。
- 覆写尺寸时从捕获的内层读取 `it.contentMinWidth`。查询 `instance.contentMinWidth` 会回到最外包装，可能递归进入同一个覆写。
- 装饰器随声明重新构建。字段适合存本次构建的值、回调或模型引用。跨帧状态由属性作用域或调用者的模型持有。
- 需要协程作用域时，在对象体里提前取 `val coroutineScope = local.coroutineScope`。放在回调里取只在回调触发的那一帧被访问，会被当成过期项回收。
- 覆写带上下文参数的成员时，必须逐字复制 receiver 列表与泛型参数（`context(...)` 与 `<RP>`），否则不构成有效覆写。
- `DslComponentImpl` 与 `DslScopeImpl` 的 `instance` 只能写入一次。普通 `DslChild.change` 只替换子槽中的引用，已经写入的 `instance` 不会跟着变。装饰链应在 `attachInstance()` 前完成。

### 装饰器目录
效果类（绘制在内容下层或上层）：

| 装饰器 | 作用 | 绘制位置 |
| --- | --- | --- |
| `background` / `backgroundImage` | 纯色 / 图片底 | 内层之下 |
| `outline` / `highlightBox` | 边框 / 高亮框 | 内层之下 |
| `containerBackground` / `slotBackground` / `tooltipBackground` | 原版风格的容器、槽位、提示底纹 | 内层之下 |
| `mask` / `hoverMask` | 整体遮罩 / 悬停高亮 | 内层之上 |
| `shrink` | 上报尺寸为 0，配合外层容器决定实际大小 | 改测量 |
| `widthRate` / `heightRate` | 按比例缩放上报尺寸 | 改测量 |
| `animateHeight` / `animateWidth` | 尺寸变化走动画 | 改测量 |
| `renderScissor` | 绘制裁剪 | 裁剪 |
| `reverseChildren` | 子节点逆序绘制 | 改顺序 |
| `rotate` / `scale` / `move` / `shear` / `perspective` | 视觉变换 | 变换 |

带参数为"单位值"的变换装饰器（`rotate(0.0)`、`scale(1.0)`、`move(0.px)` 等）会直接返回自身，不产生包装对象。

事件类：

| 装饰器 | 作用 |
| --- | --- |
| `clickable` | 鼠标点击与回车激活，触发按钮音效 |
| `onHovered` / `onHoverChanged` | 悬停回调 |
| `onFocused` / `onFocusChanged` | 焦点回调 |
| `narrate` | 提供无障碍朗读文本 |
| `tooltip` | 提供提示内容 |
| `onFilesDropped` | 文件拖放 |
| `scissor` | 裁绘制并裁输入；输入上只筛按下/拖放/滚轮，移动与松开透传 |

`clickable(enabled = false)` 让原节点直接留在槽中。启用时先让内层处理，只有左键在矩形内且内层未消费时才播放音效、执行回调并消费按下。已聚焦时也可由 Enter 激活。

## 生命周期
宿主写入 `root.rect`，以渲染器、绘制参数和鼠标位置作为上下文调用 `root.component.render()`。稳定的 `DslRootComponent` 推进根帧号，把视口复制到各挂载子节点，再逆序调用各 Screen 的 `render()`。每个 Screen 在这个入口内驱动自己的内容节点。对内容节点的约定依次为

1. `build()`：执行 body，产出子节点，然后递归 `build()` 子节点；
2. `layoutHorizontal()`：父节点在自己可用区间内摆放子节点，然后递归；
3. `layoutVertical()`；
4. `render()`。

普通主树先整体做横向布局，再做纵向布局，文本换行因此可以使用已分配宽度。`DslScreen.build` 先替换主子组和 Overlay 组，主树布局后再分批构建 Overlay，末尾加入内建 Tooltip 和 IME 浮层。候选内容没有单独的提交或恢复阶段，构建失败可能留下部分新子组。Screen 级帧末清扫见[身份与属性](identity)。

`LateBox` 在第一次纵向布局运行内容块，同一帧后续纵向调用直接返回。`LazyColumn` 和 `LazyRow` 在容器构建时声明并挂接直接子节点，`LazyScrollable.loadItem` 再按 Scroller 的测量需求构建条目子树。绘制只遍历布局选出的 `visibleChildren`，默认的 `DslScope` 事件、查询和导航仍以 `children` 为入口。惰性列表与节点阶段规范的差异见[布局顺序](layout.md#布局顺序)。

### 事件路由
`DslScope` 是"容器 + 事件路由器"的默认实现。它的策略是：

| 事件 | 策略 |
| --- | --- |
| `keyDown` / `keyUp` / `mouseDown` / `mouseUp` / `charTyped` / `dropFiles` | **正序**遍历子节点，第一个返回 `true` 的胜出并停止传播 |
| `mouseMove` | 遍历全部子节点，无"消费"概念 |
| `mouseScrollVertical` / `mouseScrollHorizontal` | **余量递减**：把未消费的量传给下一个子节点，减到 0 立刻返回 |
| `testHit` | 正序找到第一个满足谓词的子节点，否则回退到自身 |

滚动事件返回余量而不是布尔值，是为了让嵌套滚动容器可以自然协作：内层滚到底之后余量外溢给外层。

### 渲染顺序与命中顺序的一致
`render()` 用 `children.asReversed()` 遍历，而 `testHit` 与事件用正序遍历。两条看似矛盾的规则合起来给出一个不变式：

> **声明靠前 = 绘制在更上层 = 命中优先。**

`asReversed()` 是因为绘制是按顺序覆盖的，先画的在下层；命中从前往后探测，先声明的先被命中，正好对应"最上层优先"。用户不需要记住这两套遍历方向，只需要记住"写在前面就在上面"。

### `testHit` 的谓词语义
`testHit(mouse) { it.takeIf { ... } }` 里的 `get` 是**可失败的谓词**：返回 `null` 表示"这个组件不满足条件"，探测会继续找兄弟节点；返回非 `null` 则选中。因此它的语义是"最上层满足条件的组件"，可以一次查询焦点组件、悬停组件、可朗读组件等。

无坐标重载 `testHit { }` 用于按身份定位组件（例如找当前焦点组件），不需要鼠标位置。

裁剪与变换装饰器分别覆写带坐标的 `testHit`，使用本层矩形做门控或把位置逆变换后交给内层。装饰顺序决定使用的坐标空间。无坐标查询不经过这些空间检查。

## 全局状态
每个 Root 有一份焦点、悬停、朗读与 IME 预编辑状态。挂载 Screen 时，`DslRoot.children.collect` 把该状态写入 Screen 的 DataStore；组件通过 DataStore 查询。卸载只摘除子槽，保留挂载状态引用，也不会自动清掉 Root 的焦点或组合状态。`root.setFocus(identity)` 可直接记录身份，显式传 `null` 清除；组件查询 `isFocused` 时还会检查 `focusable`。具体路由见[事件与焦点](event)。

全局事件从根节点向下派发，顺序是**后序**的（先子后父）：子组件先知道自己失去了焦点，父容器最后才看到变化，便于父容器在子组件已更新后再做整体反应。

`preedit` 的派发规则特殊：文本非空时**只**发给当前焦点组件（避免所有输入框都显示同一段组合文本）；文本为空时**广播**给全部组件，作为"组合结束"的信号。

## 编写一个新组件
1. 用 `Spacer(modifier, id).change { object : DslComponent by it { ... } }` 起手，只覆写需要的成员（`Spacer` 内部就是 `DslComponentImpl`，但它是 `internal`，用户侧只能走这个工厂）；
2. 需要一个容器就用 `Scope(modifier, id, 横向 aligner, 纵向 aligner, function)`，再 `change { object : DslScope by it as DslScope { ... } }`；
3. 想暴露自定义尺寸，覆写 `contentMinWidth` / `contentMinHeight`；需要让子节点参与测量，遍历 `instance.children`，用 `outerMinWidth` / `outerMinHeight` 自行求和或取最大值；
4. 需要在同一个组件上继续叠加行为，返回 `DslChild`（而不是 `Unit`），这样调用者能链式调用装饰器；
5. 必须在构造期读取的东西（尺寸、颜色、主题）直接读；必须每帧保持的东西（状态、协程）走属性作用域。

如果组件需要在布局完成后才知道自己要构建什么（典型是自适应宽度的延后布局），可以覆写 `layoutVertical()`，在那里执行 `buildThis` 并自行调用 aligner——`LateBox` 就是这么做的，代价是它无法再被子节点撑大。
