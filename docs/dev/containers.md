---
title: 容器与内建组件
nav_order: 5
parent: Dev
---

# 容器与内建组件
`dsl.ui` 用 `DslScope` 或 `DslComponent` 委托实现组件。布局容器通过内部 `DslScopeImpl` 共享构建和布局流程，`Scope` 提供可配置对齐器的公开入口。常用容器的差异在于对齐器、最小尺寸和导航顺序。交互控件及组合方式见 [控件与装饰器](widgets)。

## 布局容器
| 组件 | 水平 aligner | 垂直 aligner | `contentMinWidth` | `contentMinHeight` |
| --- | --- | --- | --- | --- |
| `Box` | `simplePlace` | `simplePlace` | 子节点最大宽度与自身声明取大 | 子节点最大高度与自身声明取大 |
| `Row` | `weightedStrictByMin` | `simplePlace` | 子节点宽度之和与自身声明取大 | 子节点最大高度与自身声明取大 |
| `Column` | `simplePlace` | `weightedStrictByMin` | 子节点最大宽度与自身声明取大 | 子节点高度之和与自身声明取大 |

`Box` 的测量值是"取大"而不是"求和"，因为它的子节点是层叠的，彼此不争夺空间。`Row` / `Column` 则必须在主轴方向求和——这正是"父容器会被子组件撑开"的来源。

`Row` 与 `Column` 都允许覆写主轴 aligner，因此可以做出"末尾对齐""等距分布"等变体，而不需要新的容器类型。

## 三个辅助容器
### `Spacer`
`Spacer` 是"什么都不画"的占位容器。它的价值在于让"剩余空间"变成一个可以被 `weight` 争夺的对象：

```kotlin
Row {
    Button { }
    Spacer(Modifier.weight(Double.MAX_VALUE)) { }
    Button { }
}
```

因为没有内容，它的最小尺寸是 0，可以让出全部空间。它没有 body 参数，`id` 是必填项——按惯例调用点写 `Spacer(...) { }`，那个空 lambda 落在 `id` 槽里充当声明位置标识。

### `ShrinkBox`
`ShrinkBox` 把 `Box` 的内容最小尺寸通过 `shrink` 覆写为零，再用 `scissor` 包住绘制与新输入的命中。显式的修饰符尺寸仍参与父级分配。

用途是"内容比容器大时不要撑大容器"。因为上报尺寸归零，父容器不会为它预留空间，实际大小完全由父容器分配；超出的部分被裁掉。注意 `shrink` 只改变**对外上报**的尺寸，`Box` 内部对子节点的测量仍然照常。

### `LateBox`
`LateBox` 解决"必须在知道自己被分配了多少空间之后，才能决定构建什么内容"的问题——典型场景是内容需要按宽度换行或按宽度选择布局。

它的实现很直接：把 `build()` 与横向布局都留空，等到 `layoutVertical()` 时才

1. 在自己的矩形内执行内容函数（内容函数的接收者是一个 `Rect`，可以直接读宽高）；
2. 给子节点挂载并递归 `build()`；
3. 用 `simplePlace` 依次做横向与纵向对齐。

父级仍先完成横向分配。`LateBox` 在纵向阶段才启动子树的横纵两轴布局，子节点的最小尺寸无法再撑大已分配的容器。内容构建时恢复声明处的色域。

作为 `LazyRow` 的直接条目时，`LateBox` 在条目可见且懒行分配最终高度后执行内容函数，此时可以用实际宽高选择子布局。

它的垂直 aligner 是硬编码的，不可配置。

帧戳用于防止内容函数重复注册子节点，不是重排接口。同帧修改已布局实例的矩形再调用纵排，违反[布局顺序](layout.md#布局顺序)；`LateBox` 不保证按新矩形重新布置后代。

## Overlay
`Overlay` 与其它容器最根本的差别是：它**不注册到父节点的子节点列表**，而是注册到上下文里的一个独立的 `overlays` 收集槽。

这带来两个结果：

- 它可以脱离父节点的布局约束，自由定位到屏幕任意位置；
- 它由 Screen 单独管理，支持"构建过程中又产生新的 Overlay"这种迭代嵌套。

Screen 的构建分三个阶段：主树 → 循环处理 Overlay 批次（每一轮都可能产出新批次）→ 提示层。最终子节点列表被重排为 `提示层 + Overlay 层 + 主树`，配合逆序绘制得到 z 序 `提示层 > Overlay 层 > 主树`。

主树从构建到纵排结束都可以登记普通 Overlay。比如 `LateBox` 在纵排中声明的浮层，进入本帧的第一批，等主树排完才按最终锚点布局。同一批按实际登记顺序排列，先登记的后画，重叠处先收到点击。普通浮层在自身构建或布局中登记的浮层仍进入下一批；提示层不在这个收集范围内。

收集只看声明是否执行，不判断声明处是否可见。懒列表在布局中为测量离屏项而执行的声明，也可能产生屏幕浮层；浮层不继承列表的裁剪。

`Overlay` 的定位完全交给 `OverlayAlign`，由它在横纵两个方向分别计算区间。

### `OverlayAlign` 的六种策略
| 策略 | 定位方式 |
| --- | --- |
| `FixRect(rect)` | 直接使用给定矩形（两个轴都原样复制） |
| `InsideRect(rect)` | 放在给定矩形**内部**，按自身 `align` 贴边或居中，尺寸取自身最小尺寸 |
| `OutsideRect(rect)` | 放在给定矩形**外部**，按自身 `align` 贴边 |
| `ToPoint(point)` | 以给定点为基准按自身 `align` 摆放 |
| `AutoToPoint(point, keepin)` | 跟随一个点，若超出 `keepin` 则自动翻到另一侧，再不行则贴边 |
| `AutoToRect(rect, keepin)` | 贴在给定矩形下方，若下方放不下则翻到上方 |

`AutoToPoint` 的两个轴偏好不同：水平方向优先向右、放不下则向左、仍放不下就贴右边界；垂直方向优先向上、放不下则向下、仍放不下贴下边界。

`AutoToRect` 水平从锚点左边界开始，垂直优先锚点下侧，空间不够时翻到上侧。两种自动定位都在选侧后把起点夹到 `keepin`。若浮层尺寸超过视口，起点贴低边，尺寸仍由内容确定。

`DslChild.Overlay` 以当前组件的矩形作为 `FixRect`，在同一布局位置构建调用者提供的浮层内容。

### `MouseTip`
`MouseTip` 就是 `Overlay` 加 `ToPoint(鼠标位置)`：它始终贴在鼠标旁，**不跟随屏幕边界**，超出屏幕时不会自动翻转。需要自动避让时应改用 `AutoToPoint`。

### 提示层
Screen 每帧自动构建两层 Overlay：

- **IME 预编辑浮层**：找到当前焦点组件，取其 `preeditArea` 经 `relativeTransform` 变换到屏幕空间，在 `AutoToRect` 定位下画一个白底绿框的浮层显示组合文本。该浮层的装饰器在渲染时把自己最终的矩形回报给后端，作为平台输入法候选窗口的位置。
- **Tooltip**：优先取鼠标位置命中组件的 `tooltip`，否则取焦点组件的 `tooltip`。鼠标悬停时用 `AutoToPoint` 跟随鼠标；键盘焦点（鼠标不在组件上）时用 `AutoToRect` 锚在焦点组件上。

普通 Screen 自动构建这里的提示层。`tooltip` 装饰器只提供内容，Screen 选择命中的提示并放进浮层。`selfRenderPreedit` 为真的组件走 Root 的编辑框候选区上报路径。组合来源和两条绘制路径见 [文本](text#输入法预编辑)。

## 叶子组件
| 组件 | 说明 |
| --- | --- |
| `ColorRect` | 纯色矩形，没有 body 参数 |
| `DefaultBackground` | 铺一层原版风格的界面背景，通常放在 Screen 内容最后 |
| `TextFlatten` / `TextFoldable` / `TextAutoFold` | 文本，见 [文本](text) |
| `Image` / `Item` | 图像与物品图标，见 [图像](image) |

`ColorRect` 接受 `modifier` 与 `color`，`id` 必填。仓库中的调用惯例是写 `ColorRect(modifier, color) { }`——尾随 lambda 落进 `id` 槽，充当声明位置标识（见 [身份与属性](identity)）。这是刻意借用约定而非冗余代码，但它确实容易被误读，且一旦把该调用点的 lambda 提取或内联，身份就会改变。

## 测试范围

`DslContainerTest` 检查 `LateBox` 的重复构建防护、Overlay 身份及延迟声明的浮层锚点和点击顺序。`OverlayAlignTest` 检查锚点靠近边界与自动翻转的位置。实际裁剪、样式像素和提示遮挡由对应后端的输出验证。
