# MCP 控制接口可行性调查

调查日期：2026-11-16。本文依据当前工作区的项目源码和官方接口文档，评估 [项目计划](plan.md) 中的工具。**尚未创建本模组、编译或运行端到端原型**；“可行”表示找到了实现路径，不代表已验证兼容或效果。

## 已访问的项目与版本事实

| 项目 | 已核实内容 | 对本项目的影响 |
| --- | --- | --- |
| Minecraft / Yarn | [1.21.11+build.1 的 `MinecraftClient`](https://maven.fabricmc.net/docs/yarn-1.21.11%2Bbuild.1/net/minecraft/client/MinecraftClient.html)、[`Screen`](https://maven.fabricmc.net/docs/yarn-1.21.11%2Bbuild.1/net/minecraft/client/gui/screen/Screen.html)、[`ChatHud`](https://maven.fabricmc.net/docs/yarn-1.21.11%2Bbuild.1/net/minecraft/client/gui/hud/ChatHud.html) 等映射可查。 | 可据此设计直接调用；最终以选定版本的 mapping 为准。 |
| Fabric | [客户端按键映射/tick](https://docs.fabricmc.net/develop/key-mappings) 与 [`runClient`](https://docs.fabricmc.net/develop/getting-started/intellij-idea/launching-the-game) 有官方说明。 | 客户端模组和 tick 控制路径明确。 |
| MCP Java SDK | [现代服务端](https://java.sdk.modelcontextprotocol.io/latest/server-modern/)提供 Streamable HTTP 的 Servlet transport；[新旧协议不能互通](https://java.sdk.modelcontextprotocol.io/latest/overview/)。 | 需嵌入 Servlet 容器并按目标 Agent 的协议版本选择现代或旧版服务端。 |
| [JsMacros](../JsMacros/gradle/libs.versions.toml) | 本地分支目标 MC 1.21.11，构建指定 `devNamespace("yarn")`；[Graal JS 实现](../JsMacros/extension/graal/src/main/java/xyz/wagyourtail/jsmacros/graal/language/impl/GraalLanguageDefinition.java)使用 `Context`。 | JS 引擎方案可借鉴；其完整宏运行时属于另一套生命周期。 |
| [SlimefunHelper 基础目录](../slimefunhelper/gradle.properties) / [1.21.11 分支](../slimefunhelper-1.21.11/gradle.properties) | 基础目录为 MC 1.20.1；1.21.11 分支有 [模块管理器](../slimefunhelper-1.21.11/src/main/java/me/matl114/hacks/api/ModuleManager.java) 和 [Via 接入点](../slimefunhelper-1.21.11/src/main/java/me/matl114/hooks/ViaFabricPlusHooks.java)。 | 不能把基础目录的 jar 直接作为 1.21.11 依赖；功能接入要按所选分支适配。 |
| [Baritone](../baritone/gradle.properties) | 本地目标 MC 1.21.11；公开的 [`IBaritone`](../baritone/src/api/java/baritone/api/IBaritone.java)、[`ICustomGoalProcess`](../baritone/src/api/java/baritone/api/process/ICustomGoalProcess.java) 和 [`IWorldScanner`](../baritone/src/api/java/baritone/api/cache/IWorldScanner.java) 可查。 | 寻路和扫描有 API；本地构建使用 Mojang/Parchment 命名，和 Yarn 项目需要 remap 或适配。 |
| [ViaFabricPlus 旧目录](../ViaFabricPlus/gradle.properties) / [1.21.11 目录](../ViaFabricPlus12111/gradle.properties) | 两份本地副本分别目标 MC 1.21.6、1.21.11；[1.21.11 API](../ViaFabricPlus12111/viafabricplus-api/src/main/java/com/viaversion/viafabricplus/api/ViaFabricPlusBase.java)提供 `getTargetVersion()`、`setTargetVersion(...)`；旧版可能使用不同包名和入口。 | 目标协议查询和选择应由模组端适配不同 ViaFabricPlus API；不向 MCP 客户端暴露模组版本差异。 |
| [ViaVersion](../ViaVersion/api/src/main/java/com/viaversion/viaversion/api/protocol/version/ProtocolVersion.java) | `ProtocolVersion.getProtocols()`、`getClosest(String)` 可用于枚举和解析协议名。 | 选择协议时应从注册表查找并校验，不直接构造任意版本对象。 |

上表是**已检查的本地副本**，不是最终要加载的版本矩阵。所有项目同处父目录，不等于它们能在同一 `runClient` 实例中共存。

## 逐项可行性

| MCP 工具 | 判断 | 依据、实现路径与边界 |
| --- | --- | --- |
| `connection` | 高；Via 部分取决于模组存在 | 客户端连接状态/服务器信息可从 `MinecraftClient` 和网络处理器读取。若有 ViaFabricPlus，仅返回当前选中的目标协议；不同模组版本由服务端适配层读取。SlimefunHelper 的 [ViaFabricPlusHooks](../slimefunhelper-1.21.11/src/main/java/me/matl114/hooks/ViaFabricPlusHooks.java)展示了新版 `ViaFabricPlus.getImpl().getTargetVersion()`、旧版 `ProtocolTranslator.getTargetVersion()` 与缺失时 fallback 的路径。未安装时返回原生协议并标注来源。服务端实际运行版本不能仅由目标协议推断。 |
| `via_protocol`（新增） | 高；要求 ViaFabricPlus | 列表模式枚举当前适配器支持的协议；设置模式先把请求解析为已注册的 `ProtocolVersion`，再由对应 ViaFabricPlus 适配器调用设置接口，回读目标协议。新版可使用 `setTargetVersion(...)`；旧版入口和语义需单独验证。优先在未连接时切换；已连接时该设置是否即时影响会话需原型验证，不能承诺自动重连或立即切换服务器协议。缺少模组时返回 `unavailable`。 |
| `world` | 坐标查询高；扫描中等 | 已加载客户端世界可读取方块状态、方块实体及环境信息。稀少矿物扫描只能反映客户端已收到的区块数据；未加载区域、服务端隐藏的矿物或反作弊替换的方块无法从客户端真实读取。Baritone 的 `IWorldScanner` 是可选参考，但核心扫描不应依赖 Baritone。大量结果按游标/分页持续返回，任务分 tick 执行以免卡帧。 |
| `entity` | 高；详情受同步范围限制 | 客户端世界中的已跟踪实体可按 UUID、位置、类型列出或范围过滤。单实体详情可返回客户端已有字段；服务端未同步的 NBT、内部状态和离线实体不可保证获取。列表严格只给 UUID、坐标、类型。 |
| `player` | 高；部分界面数据中等 | 本地玩家位置、朝向、物品栏与 `MinecraftClient.crosshairTarget` 可读；`currentScreen` 可识别界面。Screen 私有状态及容器数据可能需要专门适配，不能承诺任意第三方 GUI 的所有数据。 |
| `chat` | 高 | [`ClientPlayNetworkHandler`](https://maven.fabricmc.net/docs/yarn-1.21.11%2Bbuild.1/net/minecraft/client/network/ClientPlayNetworkHandler.html)有 `sendChatMessage` 和 `sendChatCommand`。按输入是否以 `/` 开头分派；“发送成功”与服务器实际接受/执行是两个结果。 |
| `input` | 高；冲突管理必须实现 | [`KeyBinding.setPressed`](https://maven.fabricmc.net/docs/yarn-1.21.11%2Bbuild.1/net/minecraft/client/option/KeyBinding.html)支持持续状态；Fabric 客户端 tick 可应用完整快照。新请求覆盖旧状态和旧定时；无玩家、GUI 切换、退出时释放。需处理物理键盘输入与其他模组同时写同一绑定的冲突。 |
| `look` | 高 | 客户端玩家 yaw/pitch 可在客户端线程设定或增量调整；视角最终值可回读。服务器可能校正位置/方向，故响应表示客户端当前值。 |
| `action` | 中高 | JsMacros 现有 [交互实现](../JsMacros/src/client/java/xyz/wagyourtail/jsmacros/client/api/helper/InteractionManagerHelper.java)使用客户端攻击/使用路径，可参考离散点击。`holdUse`/`holdAttack` 需结合按键状态与 tick 行为验证持续使用、挖掘冷却和释放，不应只循环调用一次点击方法。 |
| `gui` | 中 | [`Screen.children()`](https://maven.fabricmc.net/docs/yarn-1.21.11%2Bbuild.1/net/minecraft/client/gui/screen/Screen.html)可枚举子 `Element`；点击/拖动/滚动可经 `Screen` 事件接口。自绘内容不一定在 children 中。仅调用 `mouseMoved` 可能不会改变真实指针位置或悬停渲染，虚拟 GUI 坐标与实际光标同步需要原型验证；`HandledScreen` 的槽位操作也需独立验证。 |
| `chat_history` | 中高 | `ChatHud` 有存储显示消息的私有 `messages` 和另一个发送输入历史 `messageHistory`；后者**不是**收到的聊天记录。读取显示历史需 Mixin accessor 或自行订阅消息并维护缓存，决定是否包括系统消息、是否保留样式。 |
| `screenshot` | 高 | 原版 [`ScreenshotRecorder`](https://maven.fabricmc.net/docs/yarn-1.21.11%2Bbuild.1/net/minecraft/client/util/ScreenshotRecorder.html)提供 `saveScreenshot`/`takeScreenshot`。捕获可能经回调完成；应在回调后再返回 MCP image 内容或文件引用，不能只返回“截图已请求”。需限制图片大小和生命周期。 |
| `execute_js`（待实现） | 技术上可行；工作量/权限风险高 | JsMacros 的 Graal 实现证明了 JVM 内运行 JS 并访问 Java 对象的路径。新模组可直接暴露 `MinecraftClient` 等原生对象，不提供 helper；脚本执行和游戏对象操作需尊重客户端线程。`runClient` 中能否使用 Yarn 名称由实际 Gradle/Loom dev namespace 确认；生产环境名称可能不同。JS 可执行任意 JVM 可访问操作，须单独启用并隔离权限。 |

## 可选模组接入

| 接入 | 判断 | 具体条件 |
| --- | --- | --- |
| JsMacros 脚本宏 | 中 | 本地 [核心 `Core.exec`](../JsMacros/src/core/java/xyz/wagyourtail/jsmacros/core/Core.java)与 `FJsMacros.runScript` 支持脚本执行；需确认模组实例获取、宏目录、语言扩展加载、回调与脚本完成状态。它与独立 `execute_js` 不是同一接口。 |
| SlimefunHelper 功能 | 中 | 1.21.11 分支通过 `HackModules.main`、`ModuleManager.getModule/getModules` 提供模块访问入口；可优先暴露模块状态及少量明确的功能。没有统一稳定的外部 MCP/公共 API 承诺，直接绑定内部类会随分支变化。 |
| Baritone 寻路 | 中高 | `BaritoneAPI.getProvider().getPrimaryBaritone()`、`getCustomGoalProcess().setGoalAndPath(...)` 提供目标寻路；`getPathingBehavior().cancelEverything()` 提供取消。需解决 Yarn 与 Mojang/Parchment 命名及构建产物 remap，再验证与本模组 `input` 的控制权冲突。 |
| ViaFabricPlus | 高，作为 `connection`/`via_protocol` 的可选依赖 | SlimefunHelper 的 Hook 证明可做多版本兼容适配；应按模组存在性与 API 能力选择新版或旧版适配器。其 `getCurrentVersion` 只实现读取，协议选择需要为每种适配器分别确认写入口。 |

## 关键结论与实施顺序

1. 核心 MCP 工具均有可行实现路径；最不确定的是跨版本 GUI 的完整 elements/悬停行为、客户端扫描结果的完整性，以及持续挖掘语义。
2. `connection` 只返回当前目标协议及来源，不返回 ViaFabricPlus 模组版本；新增 `via_protocol` 枚举和选择协议。模组端按不同 ViaFabricPlus API 版本选择适配器；设置成功后回读目标协议，已连接时明确报告生效范围。
3. 先选定统一的 Minecraft、mapping、Fabric/Java 版本，并用实际 Agent 做 MCP 协议握手或发现验证。当前可对照的本地 1.21.11 项目包括 JsMacros、SlimefunHelper 分支、Baritone、ViaFabricPlus 分支，但不能跳过构建/运行兼容性检查。
4. 先实现连接/状态/输入/聊天，再做 GUI、截图与扫描，最后做 JS 和可选模组接入。每项只在同版本 `runClient` 联调通过后标记为“已验证”。