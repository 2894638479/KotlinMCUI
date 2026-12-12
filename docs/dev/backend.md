---
title: 后端
nav_order: 9
parent: Dev
---

# 后端
核心库不认识任何 Minecraft 类型。所有平台能力都通过 `backend` 包的接口暴露，由配套的后端 mod 实现——这样核心库能独立编译测试，也能让同一个 jar 适配不同加载器与不同游戏版本。

这一页讲**契约**。官方实现（独立仓库）是怎么满足它的、踩了哪些平台限制，见 [Fabric 后端实现](backend-fabric)；后端的使用与构建见[后端](../backend/index)一章。

## 接口组合
没有"后端对象"这个东西了。后端按职责分别实现下面几个接口，框架只认这些接口，不认"一个实现了全部的后端"：

两组的边界有一条判据：**元数据是"进程启动时就可读、且必须无副作用的事实"，工具是"需要一个活着的平台才能执行的操作"**。名称、本地化与打开链接都要求平台已经起来，所以它们属于工具而不属于元数据。

| 接口 | 职责 | 归属 |
| --- | --- | --- |
| `DslPlatformMetadata` | 目录、游戏版本、加载器、运行环境 | 进程级 |
| `DslPlatformUtils` | 本地化、退出、图像加载与重载、世界判定、可选的游戏页面工厂 | Screen 可注入，进程可发布默认工具 |
| `DslRootUtils` | 剪贴板、朗读、按钮音效、打开链接、截图、会话调度器 | 每个根 |
| `DslRootRenderer<RP>` | GUI 尺度、图元、原生装饰与物品、裁剪、变换、取字体 | 每个根 |
| `DslRootInput` | 按键/鼠标状态查询、鼠标位置、IME 候选区 | 每个根 |
| `DslRootScreenFactory<SC>` | 创建 Screen | 每个根 |

一个对象可以同时实现多个接口（例如 `DslPlatformUtils` 与 `DslRootUtils` 用同一个实现），实现者不因"分了接口"就必须拆成多个对象。

`DslScreenHolder<SC>` **不属于**上面任何一个，它是 `create()` 的返回值，负责持有平台侧 screen 对象并实现 `show()`。

**外部建页与内部导航分开。** 无 DSL 上下文的 `createScreen()` 从已发布的 `dslUtils.screenFactory` 取得游戏宿主已有的工厂，返回 Holder，不自动显示。该属性默认是 `null`，启动中或无此能力时调用会明确失败。它不是「第一个 Root」；Web 和 Window 不提供游戏入口。DSL 的 `showScreen()` 始终从调用页的 `dataStore.root` 取工厂并显示子页。两条路径都不向 Runtime 注册 Root。

通用几何有两个绘制入口，`renderQuad` 和 `renderTriangles`。纯色矩形、渐变矩形和贴图矩形通过扩展函数调用 `renderQuad`。后端可在该入口为无纹理且四角同色的矩形选择快速路径。原生按钮、槽位、物品等另有专门的绘制接口。

## 启动顺序：`DslRuntime`
进程级只有元数据与一组平台工具，分两段，框架为这两段各提供一个入口，模组与后端都不再自己拼接顺序：

```kotlin
DslRuntime.install { Metadata }            // 模组初始化：平台事实 + 入口发现
// …平台工具可用时，游戏页面工厂可能还未就绪…
DslRuntime.start { DefaultUtils }          // 先到先得，返回 false 表示这次没生效
```

- `install` 立刻读一次元数据，并完成**入口发现**与框架自己的**配置读取**——这些只需要元数据。
- `start` 交出 `DslPlatformUtils`，只在第一次生效。第二个后端会被拒绝并记一条日志而**不抛错**：同一个游戏实例只应该装一个后端，而"装了两个"是用户的环境问题，不该升级成客户端崩溃。被拒的那一方从返回值和日志知道自己没有生效，**但照常建自己的根、照常服务**——是否自动驱动主循环由它自己决定，框架不代管。
- 两个 provider 变量（元数据、工具）是 `internal`，后端（独立模块）只能走这两个入口。两者都在锁内执行：单次语义必须在任何线程上都成立。
- 只依赖元数据的路径（配置读写、版本与环境查询）永远走 `dslMetadata`；它只来自 `install`，没有"回退去构造后端"这条路。
- 运行时的状态只有三件事：`installed`、元数据 provider、工具 provider。**没有任何根**——根属于建它的后端。

两条契约：

| 契约 | 理由 |
| --- | --- |
| 元数据实现不得有副作用 | 它在模组初始化阶段就会被读，那时窗口、渲染器、语言数据都还不存在 |
| 输出依赖就绪后才能构建与绘制界面 | 宿主负责提供 renderer、输入与调度器。是否取得进程工具发布权，与构造自身 Root 是两件事 |

## 根：由后端建、由后端驱动
框架通过 `backend` 包提供 SPI，Root 和 Screen 位于 `container` 包。后端自行构造根。

```kotlin
val root = DslRoot(input, renderer, screenFactory, rootUtils)
```

- `renderer` 可空：为空表示这个根不绘制（连字体也没有）。需要绘制的组件会在使用处响亮失败，`scale` 退回 `1.0` 只影响布局近似。
- **根不负责渲染**。每帧后端写 `root.rect`，然后在 `context(renderer, 参数, root.input.mouse)` 里调用 `root.component.render()`。顺序是契约：渲染期会把 `rect` 复制到每个已挂载的屏。
- **Screen 归创建它的 Root 所有。** `root.children.collect(screen)` 在加入树前要求 `screen.dataStore.root === root`，成功后登记该根的焦点和悬停状态。批量挂载先检查整批，遇到外根 Screen 不会挂入同批的其他项。首次读取 `children` 时工厂创建的常驻 [Overlay Screen](entry) 也须属于本根。
- `remove` 是隐藏，不是销毁；同一 Screen 可以挂回原根。要在另一窗口显示同一页面，用目标根的工厂和同一个 DSL 页面函数创建新的 Screen。宿主应保存 `collect` 返回的句柄供 `remove` 使用，不能用句柄的 `change` 代替换页。
- 同一进程里有多个后端时，各建各的根，互不可见——框架里没有"进程根"这个概念。

| 宿主 | 启动与 Root | 一帧的数据流 |
| --- | --- | --- |
| Fabric 1.20.1 `a7a7fa2` | Fabric 初始化元数据，窗口构造后发布工具。后端创建自己的 Root，发布成功才接管游戏帧和输入 | GLFW 的鼠标与按键回调进入 Root，GUI 钩子按窗口尺寸驱动根，在 `Renderer.endFrame` 回放 |
| Web `da31737` | 命令行入口初始化，`WebBackend.adoptRoot` 尝试发布工具并组装一个共享 Root | 连接输入排入串行帧线程，服务端使用 canvas backing 尺寸构建并录制。浏览器按序回放 |
| Window `4cefc96` | 游戏由无界面后端触发入口启动，standalone 自己完成启动。`WindowSession` 创建 Root | AWT 输入和 Swing 重绘在 EDT 执行。面板逻辑尺寸驱动布局，Java2D 即时绘制 |

### Root 关停

只有整个输出结束时才关停 Root。普通换页、返回、最小化窗口都不关停 Root。没有额外页面需要清理时，宿主可以在会话线程、帧外直接调用 `root.close()`。需要跨线程发起或保留了页面栈的宿主按下面的顺序执行：

1. **停止接受新工作**：调用 `root.beginClose()`，可以从其他线程发起。`root.isClosed` 从这时起就为 `true`，不代表资源已清理完毕。Root 拒绝新帧、挂载和设置焦点，仍允许卸载。也不能绕过 Root 直接对 Screen 发起新的构建或绘制。
2. **宿主清栈**：等当前帧退出，在会话线程从栈顶到栈底移除页面，卸载仍挂载的页面并对每个实例调用一次 `dslScreen.close()`。这是销毁，不走返回请求，也不重新挂载父页。已经卸载、只由宿主持有的页面，Core 无法从挂载树找到。
3. **释放剩余资源**：在同一线程调用 `root.close()`。Core 记下剩余的直属 Screen（包括已创建的 Overlay），清空挂载关系和焦点、悬停身份，按实例释放这些页面，最后取消 `sessionScope` 并清理 `session` 属性。之后也不能卸载。重复调用 Root 的关闭方法不会重复清理；这不意味着可以重复调用 Screen 的 `close()`。

例如 A 打开 B、B 打开 C 后，Web 和 Window 按 C、B、A 的顺序清栈，Core 再释放 Overlay。Web 在收到停止请求时先调用 `beginClose()`，清理交给帧线程；Window 在 EDT 上完成这两步。帧循环、事件源和执行器仍由宿主管理，不能先停掉执行清理的线程。Fabric 1.20.1 的页面切换不走这条路径。

关停时即使 C 的清理抛错，也要继续清理 B、A、Root 和宿主资源。等收尾完成后向关停调用者报告首个异常，后续错误附在原异常上。不要因为某一页失败就退出清栈循环，也不要让最后一次清理覆盖之前的异常。详见[清理失败](identity.md#清理失败)。

## 预览
预览是工具，不是进程事实：`DslPreview.start(root)`，**显式调用**，画进你给的那个根。平台发布不会再顺带触发它。

## 渲染原语与不变量
框架要求后端实现**两个绘制成员**：下面的 `renderQuad` 与任意多边形的 `renderTriangles`。矩形是绝大多数内容的形状，多边形只有圆、圆角一类需要逼近时才用。

```kotlin
fun renderQuad(
    rect: Rect, lt: Color, rt: Color, lb: Color, rb: Color,
    image: ImageHolder? = null, uv: Rect? = null,
)
```

四个角依次是左上、右上、左下、右下，画成 `(lt, rt, lb)` 与 `(rt, rb, lb)` 两个三角形；省略 `image`/`uv` 就是纯色或渐变填充，带上则是贴图（`uv` 给出图像像素空间里的源矩形，九宫格与平铺靠越界 UV 加环绕模式表达）。

**这个原语必须保持零分配，这是它的设计约束而不是巧合。** 参数全是 value class 或已有引用，所以框架侧的三种矩形方法自身不产生垃圾。它原本的形态是"传一个顶点列表 `List<Pair<Position, Color>>`"：`Position` 是普通类、`Color` 与 `Measure` 是 value class，装进泛型集合就会逐个装箱，实测每次纯色矩形分配 **648 B**、每次贴图矩形 **1056 B**（约 25 个对象）。九宫格一次绘制要发 9 个贴图矩形、可编辑文本的选区是**每个选中字符一个矩形**，这些调用点会把单次成本成倍放大。因此不要再引入用集合表达顶点的图元。

任意多边形走同一个接口的第二个成员 `renderTriangles`（见[渲染](render)）：它是必实现的，组件直接调用，没有"取不到就不画"的分支。实现它时要注意延迟绘制必须把调用方的数组拷一份——`renderQuad` 的顶点数固定，可以放进字段，而三角形个数不固定。

由此带来几条必须遵守的契约：

- **坐标空间统一**：`Measure`、`Position`、`Rect`、`DslRootInput.mouse`、根节点的 `rect` 处于同一空间，原点左上、Y 轴向下。`guiScale` 只用于 `.scaled` / `.unscaled` 的换算，不是绘制坐标的一部分。
- **UV 处于图像像素空间，且允许越界**。平铺（repeat）与九宫格策略依赖越界 UV 加纹理环绕模式，后端**不得**在这里做钳制。
- **`guiScale` 可以随输出尺寸改变。** 宿主在进入本帧构建前更新尺寸，组件在声明时保存 `scale` 快照。MC 取游戏 GUI 倍率，Web 按画布 backing 尺寸算，Window 按 Swing 面板尺寸算。
- **`withScissor` 嵌套求交，`withTransform` 嵌套复合。** 后端可以记录作用域，也可在原生状态切换前提交旧批次。当前三个后端的旋转、透视和无效裁剪边界见[渲染](render#旋转后的裁剪)。
- **HUD 与覆盖层要等平台就绪。** Minecraft 1.20.1 由宿主等待加载覆盖层退出，其他分支按自身 GUI 管线与资源时序处理。[Fabric 后端实现](backend-fabric)
- **`getFont(name)` 必须对同一名称返回同一实例**。文本行在布局期与渲染期分别取字体，并用引用比较判断"字体是否被换掉了"。
- **帧末必须有兜底提交**。框架不再提供 `flush()`：绘制只保证"按调用顺序发起"，什么时候真正提交是后端的事；但一帧结束前，之前排队的顶点必须全部出去。
- **输出等价于调用顺序。** 像素确定不相交且同处一组有效绘制状态的普通图元可换位。MC 默认记录顶点并按重叠顺序合批，非可移动的原生操作在其声明位置执行。`-Dkotlinmcui.order.reorder=false` 切到旧的立即路径，混合立即绘制与原版缓冲时可能不等价。测量与独立断言范围见[Fabric 后端实现](backend-fabric)。


变换与裁剪栈由后端自行用平台原生能力实现，只要满足上述语义。

## 生命周期
```kotlin
showScreen(title) { /* DSL */ }
// 等价于
checkNotNull(root.screenFactory).create(title) { /* DSL */ }.show()
```

`create()` 构造 `DslDataStore(utils, root, …)`，其中又构造 `DslScreen`。根惰性调用一次 `create("Dsl Overlay") { ... }`，取得 `dslScreen` 后直接挂载，挂载时写入与普通 Screen 相同的焦点和悬停状态引用。初始化时只取 `dslScreen`，所以 `create()` 须把注册、着色器初始化等可见副作用留到宿主管理的后续阶段。

每帧后端要做两件事：

1. 把 `root.rect` 设为整屏尺寸；
2. 在 `context(renderer, renderParam, root.input.mouse)` 里调用 `root.component.render()`，并在帧末把自己排队的顶点提交出去。

`root.component.render()` 先把视口复制给所有直接子节点，再逆序绘制，最后用当前鼠标位置更新悬停身份与朗读内容。

### 输入由后端采集
框架不采集输入。后端必须在平台回调里转发到根节点对应的方法：`keyDown` / `keyUp` / `mouseDown` / `mouseUp` / `mouseMove` / `mouseScrollVertical` / `mouseScrollHorizontal` / `charTyped` / `dropFiles` / `globalPreedit`。修饰键由后端从平台位掩码填充，框架内部不做推导。

根节点的 `mouseDown` 会先根据命中结果转移焦点，然后**仍然**把事件向下传递——点击既是焦点操作也是普通事件。

### 页面关闭

**请求关闭与销毁是两件事。** DSL 的 `closeScreen()` 调用所属页面的 `requestClose()`，由 `DslDataStore` 构造时传入的 `onCloseRequest: (DslScreen) -> Unit` 接收。参数是发起请求的实例，不能把它当成无条件弹出当前栈顶的命令。宿主的返回键也应复用相同的判断。

- **拒绝**：不卸载、不清理。Web 保留唯一的底页，Window 收起窗口。下一帧仍能使用原来的属性和任务。
- **接受**：宿主在会话线程、帧外解除该页的挂载和导航引用，对该实例调用一次 `close()`。它只终止页面并清理属性，不回调宿主。关闭隐藏页不能误关当前页。
- **临时隐藏**：打开子页只卸载父页，返回时挂回同一个父页。真正关闭的实例不能再构建、绘制、挂载或重复关闭。重新进入应再次 `create()`，不要复用旧 holder。

**用户返回和程序直接销毁的错误处理不同。** 通过按钮或 Esc 返回时，若页面已进入关闭终态，宿主记录清理回调的普通异常，仍完成父页恢复。操作已生效，不能因此把事件当成未消费，再执行一次默认返回。这条规则只适用于清理失败，不涵盖重复关闭、未卸载就关闭等调用错误，也不把 JVM `Error` 当作普通异常处理。

后端迁移时，将旧的关闭后通知 `onClose` 改为上面的请求处理函数。不能只做导航而漏掉接受后的 `close()`，也不能在拒绝前先释放属性。`DslDataStore` 构造签名已变，后端须与新 Core 配套编译。

`dataStore.pauseGame` 默认为 `true`，是否使用由后端决定。

## 后端注册与入口
后端通过 `DslRuntime.start` 交出平台工具，之后读 `dslUtils` / `dslMetadata`：

```kotlin
DslRuntime.install { Metadata }
DslRuntime.start { DefaultUtils }
```

两个 provider 是 `internal` 的 `var`，且带 `@Volatile`：写方在 `DslRuntime` 的锁内，读方（`dslUtils`、`dslMetadata`）不取锁，没有 volatile 就没有 happens-before 边，读者可以合法地一直读到 `null`。**这不是可选的优化，是发布语义的一部分。**

读口 `dslUtils` 每次访问都会调一次 provider，所以 provider 必须返回稳定的单例。

加载器侧的入口发现见 [入口](entry)。

## 线程与调度
UI 构建状态是线程受限的：`DslContext` 记录创建它的线程，所有上下文槽位读写都做线程校验。

由于**每帧都会新建一个 `DslContext`**，而组件对象会跨帧留存（它们持有创建时的上下文引用），实际约束是：`create` / `build` / `render` / 输入转发 / 关闭回调必须全部发生在同一个线程上。

调度器属于根：`DslRootUtils.sessionDispatcher` 是**会话级**的主线程调度器，供属性作用域创建协程使用（`clickable { launch { } }` 就跑在它上面），预览会话也把建屏与截图派发到它。它必须是串行调度器，不能是并行池：UI 构建状态是线程受限的。

根还持有 **`DslRoot.sessionScope`**：`SupervisorJob + sessionDispatcher`，随 `root.close()` 取消。`beginClose()` 本身不取消会话协程。

**写 `local` / `stable` 在根的会话线程上执行。** 这两个普通映射的跨线程写入会产生竞态。从其他线程修改状态时，用 `DslRoot.post` 把操作投递给 `sessionScope`。已经在会话线程上时，`post` 按 `DslRootUtils.isOnSessionThread` 的结果内联执行。内联回调的异常传给调用者，投递回调的异常由协程处理。跨线程投递按调度器队列处理，与帧循环之间没有顺序保证。从 `beginClose()` 起，新的和已排队但尚未开始的 `post` 都会跳过回调。宿主须用自己的调度器安排清理。

## 写一个最小后端
必须实现的成员分布大致是：渲染接口十余个（缩放、`renderQuad`、`renderTriangles`、原版风格的按钮/槽位/容器/提示底纹/物品/默认背景、裁剪、变换、取字体）、输入接口四个、元数据五个、平台工具四五个、根工具七八个、以及 Screen 工厂一个。

最低限度可以这样：

1. 选一个渲染参数类型 `RP` 与 screen 类型 `SC`（测试后端两者都是 `Unit`）；
2. 实现 `renderQuad` 与 `renderTriangles`。三种矩形辅助函数共用四边形原语，原生风格的装饰方法仍是独立 SPI；
3. 字体需要实现行高、字形度量、字形绘制；字形需要提供字宽、粗体偏移、阴影偏移；
4. `create()` 返回一个 holder，`show()` 里交给平台打开界面；
5. 按上面的帧循环设置视口、驱动根绘制，并提交已经排队的绘制。

测试用的假后端是这方面最可靠的样本：它把各接口分别委托给独立的小实现类，`create` 直接构造 `DslDataStore` 与 `DslScreen`，并提供一个"跑一帧"的辅助函数（设置鼠标、设置根矩形、渲染、帧后清理）。它也展示了如何用固定的字体度量（字宽与行高）让文本布局可断言。

## 平台能力的使用位置

- `isMouseDown` 的裸索引入口**不是死成员**：`isMouseDown(button: MouseButton)` 的默认实现就委托给它，而枚举重载被框架每帧调用做拖动对账（见[颜色](color)）。
- `reloadLocalImage` **不是死成员**：它是公开的用户 API，`docs/components/image.md` 明确教用户在本地文件变化后刷新缓存。DSL 层有一个同名的、要求 `DslExecuteContext` 的包装，就是给用户的事件处理器用的入口；平台层的这个方法没有框架内部调用点，但框架不调用不等于没有消费者。
- `localImage`、`remoteImage` 和 `translate` 可在帧线程调用。MC、Window 与 Web 的本地图像路径都把读盘与解码交给后台，资源就绪前返回 `ImageHolder.empty`，完成后在各自帧线程发布。
- `remoteImage` / `reloadRemoteImage` **没有默认实现**：没有 http 能力的后端也要给出实现——返回 `empty` / 空操作即可（页面照常渲染，网络图片不显示），**不要抛**。加一个默认实现会让"所有后端都必须有 http"或"所有后端都可以不管网络图片"这两种隐含契约二选一，所以交给实现方决定。
- **`start` 之前框架用 `UnpublishedUtils` 回答**：`translate` 返回 `null`（调用方回退到 key）、`isInWorld` 为 `false`、图片一律 `empty`、两个 reload 都是空操作、`quit` 直接退出进程。**全部良性，没有任何会抛异常的成员**；调度器不在这里——它属于根（`DslRootUtils.sessionDispatcher`），所以入口的 `initialize()` 可以安全地翻译文本、读元数据。
- **图片缓存淘汰是可选项**：后端可以永不淘汰。若要做，一种可行做法是——命中即刷新 `lastUsed`、每帧 `sweep`、按墙钟 TTL 淘汰、淘汰时释放纹理（mc 的 `TextureManager.release`），否则 `reloadLocalImage` 会不断留下 `minecraft:dynamic/dslimageid_N` 这类永不释放的纹理。这是**建议**，不是接口约束。
- `isInWorld` 是公开的平台查询。MC 检查游戏世界是否存在，Web 和 Window 返回 `false`。Core 测试覆盖尚未发布平台工具时的默认结果。宿主另行决定何时开始绘制。
- `openUri` 由每个 Root 的工具实现。当前内置控件没有打开链接的操作。评估公开接口时还须考虑使用库的外部页面。
