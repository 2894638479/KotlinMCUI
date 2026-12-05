---
title: 布局
nav_order: 4
parent: Dev
---

# 布局
布局要回答的是"每个组件占多大、放在哪"。KotlinMCUI 把它拆成三层：

1. **尺寸表达**：`Measure` 表示一个长度，可能是数值，也可能是"自动"；
2. **约束声明**：`Modifier` 声明期望尺寸、最小尺寸、内边距、权重、对齐；
3. **空间分配**：`Aligner` 拿到一串 `Alignable` 与一个可用区间，把每个元素的位置写回去。

第三层是策略，前两层是数据。这样容器只需要换一个 `Aligner` 就能得到完全不同的排布，而不必修改测量逻辑。

## `Measure`
`Measure` 是包装 `Double` 的 value class，构造器私有，只能通过 `Double.px` / `Float.px` / `Int.px` 或工厂方法产生。

它需要表达"数值"以外的两种意思，于是借用了两个**保留的 NaN 位模式**作为哨兵：

| 常量 | 含义 | 位模式 |
| --- | --- | --- |
| `AUTO` | 由内容或父容器决定 | `0x7FF1000000000000` |
| `AUTO_MIN` | 固定为最小尺寸 | `0x7FF2000000000000` |

两者都是 signaling NaN，所以 `isNumber` 为 `false`。判据有两个层次：

- `isNumber` 检查值是否为非 NaN，包含无穷大。
- `isAutoMin` 用原始位模式识别 `AUTO_MIN`。

`isQNaN` 判断"quiet NaN"，即普通意义上的 NaN，两个哨兵都不是。

### 算术中的传播
| 运算 | 遇到 NaN 时 |
| --- | --- |
| `plus` / `minus` | 返回该 NaN 操作数，**左侧优先** |
| `times(Double)` / `div(Double)` | 返回 `this`，位模式原样保留 |
| `unaryMinus` | 恒等（不翻转符号） |
| `div(Measure)` | 无守卫，返回**裸 `Double`** |

左右优先导致加法**不满足交换律**：

```kotlin
Measure.AUTO + Measure.AUTO_MIN   // AUTO
Measure.AUTO_MIN + Measure.AUTO   // AUTO_MIN
```

这不是缺陷而是取舍：哨兵要能穿过内边距、外边距这类算术继续存在，才有意义；而"两种自动尺寸相加"本身没有明确定义，取左侧至少是确定的。

`div(Measure)` 返回裸 `Double` 是刻意的——它用于求比例，而比例必然是普通数值。代价是没有守卫：`AUTO / 2.px` 得到 NaN，除以零得到无穷大。

### 哨兵会被"静默降级"
依赖 `AUTO_MIN` 的布局必须保留其原始位模式。取出 `raw` 再做浮点运算时，结果可能仍为 NaN，却已无法用 `isAutoMin` 认出原哨兵。

已知的这类路径：

- 普通集合的 Measure `sumOf`、`minOf`、`maxOf` 扩展会取 `selector(it).raw` 参与聚合。
- `MeasureArray.sum()`、`average()` 使用底层 `DoubleArray` 聚合。

后果是 `isAutoMin` 变假、`isNumber` 仍然为假，于是该值会被当成 `AUTO` 处理而不是 `AUTO_MIN`。凡是需要区分两种自动尺寸的地方都必须避免让值经过这些路径。

### `==` 不能区分数值语义
value class 自动生成的 `equals` 走 `Double.compare`，而 `Double.compare` 认为所有 NaN 相等：

```kotlin
Measure.AUTO == Measure.AUTO_MIN   // true
Measure.AUTO == Double.NaN.px      // true
```

因此判断自动尺寸必须用 `isAutoMin` / `bits`。同样地，把 `Measure` 当作 map 键时，所有哨兵会塌缩成同一个键。

### 数值提取
`pixelsOrElse` 是统一出口：非数值时走默认分支。在此之上有几种策略：

- `pixelsOrElse { 0.0 }`：静默回退（布局中最常用）；
- `pixelsOrElse { null }`：得到可空值，调用者自行判断；
- `pixelsOrWarn`：回退的同时打一条警告（附堆栈），用于"本该是数值却拿到了 NaN"的可疑情况；
- `requireNonNaN`：直接报错，用于不变式必须成立的位置。

`Measure.unscaled` 用 `pixelsOrElse { 0.0 }`，即**静默**把 NaN 当 0——滚动相关计算依赖这一点。

`Measure` 自带序列化器，序列化的是**位模式**而非数值，因此哨兵能完整往返。

## `Modifier`
`Modifier` 的伴生对象提供默认值。每次调用修改函数产生一个委托包装。`size`、`minSize` 分别在同一个包装中声明两轴尺寸，`padding` 在一个包装中声明四边内边距。

这是典型的不可变链：组合简单、没有别名问题、互不相关的属性与顺序无关。代价是每次修改都分配一个对象，且链的长度与修改次数成正比。

累加语义分两类：

- **累加**：`padding` 系列与 `minWidth` / `minHeight`。多次 `padding` 会相加；多次 `minWidth` 取最大值（`Measure.max` 会把哨兵也算进去）。
- **覆盖**：`width` / `height` / `weight` / `align`。后写的生效。

尺寸与最小尺寸的关系由两个派生属性定义：

```kotlin
contentMinWidth  = width.ifNan { minWidth }
contentMinHeight = height.ifNan { minHeight }
```

声明宽度是数值时就取该值，否则回退到设置的最小宽度。容器还可以根据子节点计算自己的 `contentMinWidth`。例如 `Row` 比较子项外层最小宽度之和与自身的最小宽度，再由水平适配器通过 `minSize` 报给父容器。

当前 `Modifier` 提供声明尺寸和最小尺寸，实际分配由父容器的对齐策略决定。

`DslComponentAlign` 的两轴适配器读取最外层组件。它向 `Aligner` 报告声明尺寸与最小尺寸，两者都加入本轴内边距。策略写回的是外区间，适配器把低边加上起侧内边距、高边减去末侧内边距，结果存入组件的内容矩形 `rect`。反向读取外区间时，从 `rect` 扣回这些偏移。

## `Bound` 与 `Rect`
`Bound` 是**一维区间**（`low` / `high`）及其派生操作：`size`、`center`、`isEmpty`、`contains`、`expand`、`alignIn` / `alignOut`，以及按 `Align` 从位置与尺寸构造区间的工厂。

把一维区间抽出来是这套布局能保持轴无关的原因：`Aligner` 只认识 `Bound` 与 `Alignable`，同一个策略既能用在水平方向也能用在垂直方向，不需要写两遍。

`Rect` 是四边定义的矩形，**对外不可变**（接口只有 getter），由 `RectImpl` 实现；需要才能修改的地方用 `MutRect`。两者共享同一批扩展：`width` / `height` / `center` / `isEmpty` / `contains` / `overlap` / `expand` / `bounds`。

几个实现细节体现了"用视图代替复制"的取向：

- `Rect(horizontal, vertical)` 用委托属性把两个 `Bound` 拼成一个 `Rect`，不复制数值——改 `Bound` 就能看到 `Rect` 变化；
- `Rect.fixed` 返回一个写入被忽略的 `MutRect` 视图，用来把不可变矩形接到需要可变矩形的位置；
- `Rect.empty` 是一个零尺寸sentinel；`Rect.vertices` 是只读视图而不是列表；
- `Rect.toInt()` / `toFloat()` / `toDouble()` 在任一边不是数值时返回空矩形（静默）——注意是**整个矩形**一起塌成 `(0,0,0,0)`，而不是只把坏掉的那一边填 0。

`transformedMaxBound` 在变换为单位矩阵时直接返回 `this`（引用相等短路），否则把四个顶点变换后取轴对齐包围盒。它服务于"旋转/缩放后的实际占位矩形"这一类需求。

坐标约定：原点左上、Y 轴向下，`top < bottom`。

## `Alignable` 与 `Aligner`
`Alignable` 是布局层对组件的最小视图，四个量都是**提示**，策略可以随意忽略：

| 成员 | 含义 |
| --- | --- |
| `minSize` | 至少需要多少空间 |
| `size` | 期望尺寸，`AUTO` 表示由内容决定 |
| `weight` | 分配剩余空间时的权重 |
| `align` | 在自己分到的区间内如何对齐 |

两个派生函数是策略的基础：

```kotlin
autoSizeMin = size.ifNan { minSize.ifNan { 0.px } }
autoSize(default) = if (size.isAutoMin) minSize.ifNan { 0.px }
                    else size.ifNan { default }
```

**`autoSize` 里两个分支的顺序是关键的**：必须先判 `isAutoMin`，否则 `AUTO_MIN` 会被后面的 `ifNan` 吞掉，最小尺寸约束静默退化成"由父容器分配"。

注意 `size.isAutoMin` 能生效的前提是哨兵没有被裸 `Double` 运算降级（见上文）。

### 内建策略
| 策略 | 行为 |
| --- | --- |
| `equalSpacing` | 所有元素按自身尺寸排开，剩余空间**均分到每个元素之间**（含两端各半份） |
| `close(align)` | 所有元素紧贴排列，整体按 `align` 靠 `LOW` / 居中 / 靠 `HIGH`；忽略权重 |
| `simplePlace` | 每个元素各自使用同一父区间定位。按 `align` 摆放声明尺寸，`AUTO_MIN` 使用最小尺寸，`AUTO` 默认使用父区间长度 |
| `weighted` | 声明了尺寸的元素占固定量，剩余空间按权重分给自动尺寸元素 |
| `weightedStrictByMin` | 迭代分配：按权重分剩余空间，低于自身最小尺寸的元素被钉在最小尺寸上，然后**重新分配**，直到没有元素被钉住 |
| `weightedExtend` | 每个元素至少拿到自身尺寸，剩余部分按权重分配给自动尺寸元素 |
| `equalWeightedExtend` | 与上一项类似，但剩余空间在自动尺寸元素间**等分**，不考虑权重 |

`weightedStrictByMin` 是 `Row` 和 `Column` 主轴的默认策略。它先确定数值尺寸和 `AUTO_MIN`，然后迭代分配仍为自动的元素。某项的份额低于最小尺寸时，先按最小尺寸固定该项，再分配其余空间。空间耗尽时，尚未分配的自动项也取各自的最小尺寸。

`weighted` 只有在剩余空间和总权重都大于零时才按比例分配，否则取各项的 `autoSizeMin`。当空间为正、某一项的比例份额小于其最小尺寸时，两种策略的差别就能看出来。比如两个等权自动子项共享 100 px、第一项至少需要 70 px、第二项至少需要 10 px，`weighted` 会分为 50 和 50，`weightedStrictByMin` 会分为 70 和 30。

### 谁用哪个策略
| 容器 | 水平 | 垂直 |
| --- | --- | --- |
| `Box` | `simplePlace` | `simplePlace` |
| `Row` | `weightedStrictByMin` | `simplePlace` |
| `Column` | `simplePlace` | `weightedStrictByMin` |
| `LateBox` | 自身的水平布局先跳过 | 第一次纵向布局时，以当时的矩形构建子项并用 `simplePlace` 先水平再垂直布置 |
| 文本、可滚动容器 | 视需要 | 视需要 |

`Box` 用 `simplePlace` 是"层叠"的正确语义：每个子元素都能独立使用整个区间。

`Row` 的纵向、`Column` 的横向也用 `simplePlace`。例如 `Row` 的子项高度为 `AUTO` 时，垂直方向默认占用父内容区间。固定高度或 `AUTO_MIN` 的子项按自身适配尺寸对齐。

## `Alignment`
`Align` 是轴无关的三值枚举：`LOW` / `MID` / `HIGH`。`Alignment` 把水平与垂直两个 `Align` 打包进一个 `Int`（低位字节水平、高位字节垂直），并提供 `left()` / `top()` / `right()` / `bottom()` / `middle()` 等链式写法。默认是水平与垂直都居中。

`Modifier.align { }` 的块以 `Alignment` 为接收者，返回新的 `Alignment`。额外的 `DslPreventContext` 是带 DSL marker 的上下文参数，用于限制块内的外层 DSL 调用。

## 布局顺序
**同一帧内，对同一个内容节点实例，按 `build() → layoutHorizontal() → layoutVertical() → render()` 的顺序调用，每个阶段最多一次。** 可以在完成某个阶段后停下；若本帧还需继续，只能从下一阶段接着走。不能为试算尺寸或修正结果而重复已完成的阶段。

容器开始布置子节点之前，子节点应已构建。纵向测量可以依赖横排给出的宽度，例如 `TextAutoFold` 按这个宽度折行并计算高度。绘制读取两轴完成后的几何。仅测量或被裁掉的节点可以跳过绘制。

顺序以节点为单位。Root 逐个驱动 Screen，每个 Screen 在自己的 `render()` 入口内准备内容再绘制。普通主树先递归构建，再整树横排、纵排。普通 Overlay 分批处理，Tooltip 和 IME 浮层在主树布局后创建，各自按相同顺序准备子树。

`LateBox` 可以等到自身纵排得到可用矩形，再创建子项并依次对子项执行构建、横排、纵排。子项遵守上述顺序，父级此前分配给 `LateBox` 的宽度也已经确定。

惰性列表的离屏项可以只执行测量所需的步骤。`LazyColumn` 构建条目后横排，再读高度；`LazyRow` 构建条目后即可读宽度。滚动或跳项触发的首次测量也遵循这个顺序。可见项继续完成两轴布局后绘制。[惰性列表的测量时机](scroll.md#惰性)

普通容器的 `DslScopeImpl.layoutHorizontal` 先收集水平适配器，让 `Aligner` 把子节点摆进父内容区间，再递归安排子节点的水平布局。纵向沿同样的父到子顺序使用垂直适配器。测量可读取子树的最小尺寸，实际位置由父容器写回。
