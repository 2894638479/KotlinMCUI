---
title: 控件与装饰器
nav_order: 16
parent: Dev
---

# 控件与装饰器

`dsl.ui` 提供布局容器、文本、图像和滑条等基础控件。`widget.Presets`、`Editors` 和 `Colors` 把它们组合成带样式或值绑定的界面。组件每帧由 DSL 重建，业务值由调用者的属性提供。装饰器通过 `DslChild.change` 包装当前组件，使用接口委托保留身份与布局，只覆写各自负责的能力。

## 按钮的两层入口

`dsl.ui.Button` 是任意内容的 `Box` 加 `buttonBackground(0.px)`。边框调用输出的 `renderButton`，由声明色域提供 tint，绘制时读实际组件的高亮与 `highlightable`。它为原有旁白加按钮后缀；交互由独立的 `clickable` 接入。`widget.Presets.Button` 正是两者的组合，默认 20 单位高、2 单位外边距，文字水平留 5 单位。内容版按钮默认用内容 lambda 的类作身份，文字版用动作 lambda 的类。

`clickable` 先把事件交给被包装组件。启用时赋予焦点能力，命中的鼠标左键按下或聚焦后的 Enter 按下会播放 Root 音效并调用动作。动作运行在 `DslExecuteContext` 和声明处的 `local.coroutineScope`，可以修改业务值或开关页面。平台发送 Enter 自动重复事件时，动作也会重复触发；Space 没有专门的激活处理。关闭 `enabled` 会用原组件本身，原布局和内容仍存在。这一版的测试页面用 `.clickable(page != it)` 禁用当前页签。

## 滑条的状态与释放

`Slider` 通过 `StableRW` 读写进度。数值区间用属性映射到 0 至 1，整型步进和颜色通道各在自己的属性适配层处理。拖动标志和键盘调节模式通过组件身份放在 `local`，跨连续声明帧保留。

按下时滑条用指针在组件内的位置设置进度，并把拖动标志置位。按住移动时继续按轨道与滑块尺寸换算，进度夹到 0 至 1。接收到释放后清除标志。下一帧从属性读取进度并绘制轨道、滑块和标签。旧鼠标路由将移动和释放分发到子树，故在窗口内将指针拖出轨道也能更新和结束拖动。聚焦后 Enter 切换键盘调节模式，轴向键在该模式内步进。

## 值绑定和提示

`Editors.BoolButton` 与 `Editors.EnumButton` 使用 `clickable` 更新属性，数值编辑器用同一属性给滑条和标签。`Editors.String` 把字符串属性直接交给 `EditableText`。`Colors.ColorEdit` 让预览、十六进制框、调色板和滑块共享颜色属性。其同步时序见 [颜色控件](color)。

`Presets.styledTooltip` 用主题背景和内边距包装 `tooltip` 内容。组件只提供内容，Screen 根据鼠标或焦点建立提示浮层。滚动区与 `ShrinkBox` 使用 `scissor` 限制新按下、命中、滚轮与拖放，同时继续转发移动和松手。仅限制绘制时使用 `renderScissor`。详见 [容器](containers) 和 [事件](event)。
