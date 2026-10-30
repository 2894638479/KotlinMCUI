---
title: 渲染接口边界
nav_order: 16
parent: Dev
---

# 渲染接口边界

本页记录删除 `flush()` 后的实际接口形状，不新增接口或改变现有归属。绘制顺序、坐标、裁剪与颜色语义见[渲染](render)。

## 主接口：`DslRootRenderer<RP>`

当前为 **1 个属性、11 个方法**。`RP` 是所属输出的绘制参数，通过 context 参数传递；核心不依赖 Minecraft、Java2D 或浏览器类型。

| 职责 | 成员 | 约定 |
|---|---|---|
| 输出尺度 | `guiScale: Double` | 当前输出的 GUI 缩放，供根与默认 DSL 尺度使用 |
| 四边形 | `renderQuad(rect, lt, rt, lb, rb, image?, uv?)` | 四角颜色；可选纹理及图像像素空间 UV |
| 三角形列表 | `renderTriangles(vertices, colors, image?)` | 每三顶点一个三角形；纯色步长 2，纹理步长 4；每顶点一个 RGBA 颜色 |
| 裁剪作用域 | `withScissor(rect, block)` | 嵌套求交，退出恢复，维持作用域内绘制语义 |
| 变换作用域 | `withTransform(transform, block)` | 嵌套复合，退出恢复 |
| 字体入口 | `getFont(name?)` | 默认字体用 `null`；度量可在布局阶段查询，不需要 `RP` |
| 按钮外观 | `renderButton(rect, highlighted, active, color)` | 背景，不负责按钮文字、布局或事件 |
| 槽位外观 | `renderSlot(rect)` | 物品槽背景 |
| 容器外观 | `renderContainer(rect)` | 容器背景，不负责槽位与物品布局 |
| 提示外观 | `renderTooltip(rect)` | 提示框背景；内容与定位由核心完成 |
| 屏幕外观 | `renderDefaultBackground(rect)` | 平台默认屏幕背景 |
| 物品图标 | `renderItem(rect, item, count, damage?, enchanted)` | 物品 ID、数量、耐久与附魔效果 |

除 `getFont` 外的方法都接收 `RP`；六个外观/物品方法还接收当前 `DslScaleContext`。这个尺度可被 `withScale` 改写，不应一律当作窗口的 `guiScale`。

## 文字接口链

文字绘制没有名为 `renderText` 的 renderer 方法，而是：

```text
DslRootRenderer.getFont(name)
  └─ DslFont<RP>
       ├─ lineHeight
       ├─ glyph(code): DslGlyph
       └─ renderChar(char, x, y, effectLeft, effectRight)
```

`DslFont` 要求后端提供一项属性和两个方法。`renderChar` 接收 `RP`；排版位置、字号、颜色与样式由核心给出，后端负责字形与装饰的绘制。`effectLeft/effectRight` 提供下划线等效果的左右边界。

`charAdvance(char)`、`charHeight(char)` 是默认实现，后端不必再提供新的入口。`DslGlyph` 提供 `normalAdvance`、`boldOffset`、`shadowOffset` 三项度量，`advance(style)` 为默认实现。换行、对齐、选区和编辑逻辑仍在核心，记录型后端也记录核心排好的位置。

## 不属于后端实现面的方法

- `fillRect`、`fillRectGradient`、`renderImage` 是核心扩展函数，落到 `renderQuad`。
- `fillPolygon` 是核心扩展函数，展开凸多边形后调用 `renderTriangles`。
- `ImageStrategy` 的裁剪、平铺、拉伸、九宫格等策略最终使用上述图元，不是额外的 renderer 接口。
- `imageResource` 只构造图像描述；本地/远程图片加载与刷新在 `DslPlatformUtils`，不是绘制调用。
- 截图在 `DslRootUtils.capture`，输入在 `DslRootInput`，也不算 renderer 的绘制成员。

## 提交与状态的责任

核心按调用顺序表达覆盖关系，后端须产生相同的逐像素结果。三角形数组只保证在调用期间有效；延迟后端必须在返回前读取或拷贝需要的数据。状态作用域退出后，已录制绘制仍须保留当时的裁剪与变换。

公共接口没有 `flush`、`commit`、`beginFrame` 或 `endFrame`。MC 的提交边界、窗口后端的即时绘制、Web 记录器自己的帧末 `Op.FLUSH` 都属于后端实现。它们不能反过来成为核心控件决定批次的依据。

## 需要继续确认的归属

当前 renderer 同时承载通用绘制与 Minecraft 语义：两种图元、两个状态作用域、字体和尺度属于通用绘制；五种外观方法与 `renderItem` 属于 MC 风格/平台内容。

下一步应先确定这六项是否继续由同一 renderer 提供，还是由独立的外观/物品能力提供。单纯把方法搬到新接口不会自动缩小后端必须实现的能力；还需要明确窗口、Web、无头 MC 后端如何获得相同的外观和物品内容。字体的度量与绘制目前绑定在同一个 `DslFont<RP>`，也应在决定跨后端字体归属时一起考虑。

接口签名一致不代表所有后端的像素语义已经一致。四角插值、旋转裁剪等已知差异仍按[渲染](render)中的待定项单独处理，不在本次清单梳理中修改。
