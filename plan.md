# 项目计划

## 目标与现状

开发一个 Fabric 客户端模组。模组随 Minecraft 客户端启动，在指定本机端口提供 MCP 服务，使 Agent 可以运行 `runClient`、连接客户端、读取游戏状态并执行自动化测试。

当前仓库只有规划文档，尚无可运行模组。下述名称是拟定的 MCP 工具接口，首次端到端联调后固定参数和返回结构。

## 启动与架构

1. Agent 或外部启动器先执行 `runClient`；模组加载后才开放 MCP 端口。已安装模组的普通客户端也遵循同一流程。
2. 默认绑定 `127.0.0.1`，端口由配置指定，HTTP 入口暂定 `/mcp`；端口冲突明确报错。优先采用 MCP Streamable HTTP，并与目标 Agent 客户端验证协议版本和 Java SDK 兼容性。
3. HTTP 请求在服务线程处理；Minecraft 对象读取、按键状态和界面操作切换到客户端线程。调用有超时，客户端退出时关闭服务并释放持续输入。
4. `runClient` 的映射方案由项目配置确定。JS 执行方案应基于实际运行环境中的类名验证，不预设 intermediary 或 Yarn 一定生效。

## 核心 MCP 工具

| 工具 | 查询或操作范围 | 首期要求 |
| --- | --- | --- |
| `connection` | 在线状态、当前连接的服务器、当前目标协议版本 | 从可用的 ViaFabricPlus 适配器读取目标协议；未安装时返回原生协议及其来源。 |
| `via_protocol` | 枚举并选择 ViaFabricPlus 目标协议 | 由模组端适配不同 ViaFabricPlus API；先校验支持的协议，再设置并回读；已连接时报告是否需要重连。 |
| `world` | 指定坐标的方块/方块实体/环境信息；范围扫描；稀少矿物查询 | 说明维度、范围和仅扫描已加载区域等限制。结果较多时支持分页/分批返回，不任意丢弃匹配项。 |
| `entity` | 实体列表、指定范围内实体、指定实体详情 | 列表/范围结果仅含 UUID、坐标、实体类型；详情根据 UUID 返回可读取的具体数据。 |
| `player` | 玩家信息、物品栏、朝向与坐标、`crosshairTarget`、当前打开的 Screen 及界面数据 | 各子查询有明确模式；玩家或世界不存在时返回可判定状态。 |
| `chat` | 合并指令和普通聊天发送 | 输入文本；以开头 `/` 区分指令与普通聊天，返回“已发送”与实际执行反馈的区别。 |
| `input` | W/A/S/D、sneak、sprint、jump 的持续状态 | 每次请求给出完整输入状态，覆盖前一次请求；未设置的键视为释放。可指定持续时间，到期自动释放；新请求取消旧定时。 |
| `look` | 设置或增量调整视角 | 支持 yaw/pitch，约束有效范围并返回最终朝向。 |
| `action` | `leftClick`、`rightClick`、`holdUse`、`holdAttack`（持续挖掘） | 点击为离散动作；持续动作支持定时及显式释放，后续动作的冲突规则须明确。 |
| `gui` | 仅在 GUI 打开时进行指针移动、点击/滚动，并列出可访问的 elements | 通过目标版本 `Screen`/控件接口执行；返回界面类型、元素标识、位置、文本及可用动作。关闭 GUI 后拒绝操作。 |
| `chat_history` | 读取 `ChatHud` 中的历史消息 | 支持数量/分页参数，保留消息顺序，并说明客户端可见历史的边界。 |
| `screenshot` | 调用 Minecraft 原版截图接口捕获画面 | 返回截图内容或可读取的文件引用及尺寸/格式；处理线程切换和文件生命周期。 |

`world` 的稀少矿物查询应按实际匹配数量返回；若单次 MCP 输出有大小限制，使用游标继续读取全部结果。扫描默认不强制加载区块。`entity` 详情、`player` 界面数据与截图的字段需要在目标 Minecraft 版本中核实。

## 待实现的扩展工具与接入

| 扩展 | 目标 |
| --- | --- |
| `execute_js` | 接入 JS 引擎，允许脚本直接访问运行中的 Minecraft 对象。可参考父目录 JsMacros 的实现方式，不提供额外 helper 类；Agent 根据项目源码和运行时 mapping 生成调试脚本。具体引擎、Java 互操作和线程模型需先验证。 |
| JsMacros 接入 | 检测到 JsMacros 后，允许执行其脚本宏；缺失时清楚报告不可用。 |
| SlimefunHelper 接入 | 检测到父目录 SlimefunHelper 对应模组后，开放其适合自动化测试的部分功能；接口以实际可用 API 为准。 |
| Baritone 接入 | 检测到父目录 Baritone 对应模组后，调用其寻路 API；与已有指令能力重叠的部分按实际价值选择。 |

这些扩展不阻塞核心工具。JS 直接访问对象属于高权限能力，需要单独配置启用；服务仅绑定本机仍需处理未经授权的本地请求。

## 实施阶段与完成标准

### 阶段 0：版本与接口基线

- 确定 Minecraft、Fabric Loader、Fabric API、Java、mapping、目标 Agent MCP 客户端版本。
- 验证 MCP HTTP 协议与 Java 实现；确定配置格式、端口和各工具参数/返回模式。
- 核实目标版本的客户端 tick、`Screen`、`ChatHud`、截图接口，以及不同 ViaFabricPlus 模组版本下目标协议的读取与选择接口。

**完成标准：** 版本矩阵和接口草案确定，Agent 启动客户端及连接 MCP 的步骤明确。

### 阶段 1：模组与服务骨架

- 建立 Gradle/Fabric 项目和 `runClient` 任务。
- 实现客户端入口、配置读取、MCP 服务启停、客户端线程调度，以及 `connection` 和 `via_protocol`。
- 日志输出就绪或失败信息，便于启动器等待。

**完成标准：** 独立 MCP 客户端可发现并调用工具；退出游戏后端口关闭。

### 阶段 2：状态与主要控制

- 实现 `world`、`entity`、`player`、`chat`、`input` 和 `look`。
- 在客户端 tick 应用完整输入状态；新 `input` 覆盖旧请求，处理定时、无世界、GUI 切换与退出清理。
- 对扫描和实体查询实现范围校验及分批结果。

**完成标准：** Agent 可进入测试世界，查询环境、发指令、持续移动后停止，并验证位置变化；没有遗留输入。

### 阶段 3：交互与反馈

- 实现 `action`、`gui`、`chat_history`、`screenshot`。
- 验证 GUI elements 枚举、控件操作、ChatHud 可见历史和原版截图调用。

**完成标准：** Agent 能完成包含 GUI 操作、持续挖掘、聊天反馈和截图的端到端流程。

### 阶段 4：可选接入与交付

- 按实际依赖情况实施 `execute_js`、JsMacros、SlimefunHelper、Baritone 接入。
- 编写安装、端口配置、Agent 连接、工具参数及故障排查文档。
- 处理端口占用、断线、世界卸载、界面切换和重复调用。

**完成标准：** 新环境可复现核心流程；已启用的扩展有独立可用性检查和示例。

## 可靠性与安全约束

- 默认只绑定回环地址并验证 HTTP `Host`/`Origin`；远程暴露另行设计认证。JS 执行能力单独启用。
- `input` 和 `action` 的持续操作有最大时长、显式释放及生命周期清理；后来的 `input` 请求总是完整覆盖前一状态。
- 网络线程不直接操作 Minecraft 对象。参数做范围校验，冲突操作串行化或返回明确错误。
- 查询结果保留真实匹配数量；输出过大时提供分页游标和总数，不静默截断。

## 参考资料

- [Fabric：从命令行启动客户端](https://docs.fabricmc.net/develop/getting-started/intellij-idea/launching-the-game)
- [Fabric：按键映射与客户端 tick](https://docs.fabricmc.net/develop/key-mappings)
- [MCP Java SDK：现代服务端](https://java.sdk.modelcontextprotocol.io/latest/server-modern/)
- [MCP 2026-07-28 版本说明](https://blog.modelcontextprotocol.io/posts/2026-07-28/)