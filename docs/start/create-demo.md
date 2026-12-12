---
title: Create a Demo
nav_order: 3
parent: Start
---

# 创建一个Demo
## 在 DSL 里打开子页
首先以`TestPage()`作为内容进行演示。
如果要显示一个`Screen`，可以编写如下代码：
```kotlin
showScreen {
    TestPage()
}
```
每次执行 `showScreen` 都会创建一个新页面，并交给后端显示。

`showScreen`是一个顶层函数，需要在`DslExecuteContext`环境中调用，例如写在`clickable {}`等回调里。

返回按钮调用 `closeScreen()` 请求关闭当前页。例如：

```kotlin
Presets.Button("Back") { closeScreen() }
```

打开子页时，父页只是暂时隐藏。子页关闭后，返回的是原来的父页，它的计数等状态仍在。再次打开子页会创建新实例。后端也可以拒绝关闭，例如 Web 已经没有上一页时，当前页和它的状态会一起保留。

## 从游戏按键或 Mod Menu 创建页面

以下用法需要配套的开发版 Core 和游戏后端，**已发布的 Core alpha.33 / Fabric alpha.20 不包含这个入口**。业务代码只用 Core 的 API，不需要导入后端实现。

在客户端线程的按键回调里，创建一个新页面并显示：

```kotlin
import io.github.u2894638479.kotlinmcui.dsl.createScreen

fun openSettings() {
    createScreen("Settings") { SettingsPage() }.show()
}
```

如果 Mod Menu 等宿主要接收 Minecraft 原生 `Screen`，只返回对象，由它负责显示：

```kotlin
override fun getModConfigScreenFactory() = ConfigScreenFactory {
    createScreen("Settings") { SettingsPage() }.screen as Screen
}
```

Core 不引用 Minecraft 类型，因此只在取原生对象时需要 `as Screen`。Fabric 1.20.1 在创建时记下游戏当前页面作为父页，不接收单独的 `parent`。在实际需要时创建，不要提前缓存或重用已关闭的页面。

不要在模组初始化或入口 `launch()` 中开页。游戏宿主尚未就绪或不提供游戏页面时，`createScreen()` 会抛出 `IllegalStateException`，不会改在 Web 或独立窗口中显示。DSL 内部打开子页仍然用 `showScreen()`。

## 创建自己的`Page`
只需要用自己的内容替换`TestPage()`即可。一个简单的示例：
```kotlin
showScreen {
    Button(Modifier.size(60.scaled,20.scaled)) {}
    DefaultBackground()
}
```
你将看到一个深色泥土背景（这取决于后端）和正中间的一个按钮。这个按钮不可点击。

在下一章节会开始更复杂、功能更强的ui界面。
