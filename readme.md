# Slime MCP Controller（controller-mcp）

面向 Minecraft 客户端自动化测试的 Fabric 模组（mod id `controller-mcp`）。客户端启动后在本机端口提供 MCP 服务，让 Agent 读取世界状态、发送聊天或指令、以持续 W/A/S/D 输入控制客户端，并通过聊天记录与截图取得反馈。

> 当前状态：20 个工具已实现（含 JsRunner、JsMacros、Baritone、SlimefunHelper 四个模组桥），并在 `runClient` 中端到端验证。完整接口标准见 [slime-mcp-protocol/protocol.md](../slime-mcp-protocol/protocol.md)（区分**通用**与**仅 Fabric GUI 客户端**两个等级），参数 Schema 见 [slime-mcp-protocol/tools-schema.json](../slime-mcp-protocol/tools-schema.json)。详见 [progress.md](progress.md)。

## 版本

| 项 | 版本 |
| --- | --- |
| Minecraft | 1.21.11 |
| Mapping | Yarn `1.21.11+build.5` |
| Fabric Loader / API | 0.18.4 / 0.141.3+1.21.11 |
| Java | 21 |
| MCP 传输 | Streamable HTTP（JSON 响应，不提供服务端 SSE 流） |
| MCP 协议版本 | 2025-11-25、2025-06-18、2025-03-26、2024-11-05（按客户端请求协商） |

可选依赖：ViaFabricPlus（反射适配新版 API `ViaFabricPlus.getImpl()`、`com.viaversion…ProtocolTranslator` 与旧版 `de.florianmichael…ProtocolTranslator`，已在 4.4.5 验证）；In-Game Account Switcher（IAS 9.0.6-alpha.2，同时用于 `runClient` 测试）、JsRunner（同一工作区的 `../JsRunner`，独立的 Graal JS 驱动前置）、JsMacros CE 2.0.0 / 原版 JsMacros、baritone-meteor、SlimefunHelper 1.2.2.6（1.21.11 分支 34eadaf4）。`libs/` 中的这些 jar 只用于编译，不打包进产物；原版 JsMacros 通过 `src/stubs` 中的编译期存根支持。

## 使用

```bash
./gradlew.bat runClient
```

```bash
./gradlew.bat runClient -Pmcp.port=25599
```

等待日志出现：

```
[controller-mcp] MCP server ready at http://127.0.0.1:25580/mcp
```

启动失败（如端口占用）时日志为 `MCP server FAILED to start ...`。客户端退出时服务关闭，持续输入被释放。构建产物：`./gradlew.bat build` → `build/libs/controller-mcp-0.1.0.jar`。

Agent 侧 MCP 配置示例（Claude Code）：

```json
{ "mcpServers": { "minecraft": { "type": "http", "url": "http://127.0.0.1:25580/mcp" } } }
```

## 配置

首次启动生成 `run/config/controller-mcp.json`（正式客户端为 `.minecraft/config/`）。端口也可用系统属性 `-Dcontrollermcp.port` 或环境变量 `CONTROLLER_MCP_PORT` 覆盖。

| 键 | 默认 | 说明 |
| --- | --- | --- |
| `host` / `port` / `path` | `127.0.0.1` / `25580` / `/mcp` | 非回环地址需 `allowNonLoopbackBind=true` |
| `authToken` | 空 | 非空时要求 `Authorization: Bearer <token>` |
| `allowedOrigins` | `[]` | 额外允许的 `Origin`；回环 Origin 总是允许，`Host` 必须为回环 |
| `clientThreadTimeoutMillis` | 10000 | 切到客户端线程的超时 |
| `maxHoldMillis` | 600000 | `input` / `action` 持续操作的上限 |
| `releaseInputOnScreenOpen` | true | 打开 GUI 时释放移动输入 |
| `disablePauseOnLostFocus` | true | 失焦不弹暂停菜单，避免后台测试被中断 |
| `lockCursorOnScreenClose` | `focused` | 关闭界面时是否把鼠标锁到窗口中心：`focused` 仅当窗口确有焦点（Windows 上要求是系统前台窗口：GLFW 的焦点在别的程序处于前台时仍可能为真）、未最小化且鼠标在窗口内时锁定（原版只看自身焦点标志，窗口从未获得焦点时也会锁）；`always` 原版行为；`never` 从不锁定。在游戏窗口内点击仍会照常锁定 |
| `chatLogCapacity` | 2000 | 聊天日志保留条数 |
| `maxScanVolume` / `scanBlocksPerTick` / `maxScanMatches` | 16M / 400k / 200k | 扫描体积上限、每 tick 预算、匹配数上限（超限明确报告 `truncated`） |
| `screenshotMaxWidth` | 1920 | 超过则按整数倍缩小 |
| `enableExecuteJs` | false | 开启 `execute_js`（任意代码执行，高权限） |
| `executeJsMaxTimeoutMillis` | 120000 | 单次 `execute_js` 的上限 |
| `enableJsMacrosInlineCode` | false | 允许 `jsmacros` 执行内联代码（运行已有宏文件始终允许） |

## 工具

等级：**通用** = 任何客户端（含无界面协议客户端）都能实现；**GUI** = 仅 Fabric 带界面客户端。`tools/list` 中每个工具的 `_meta["controller-mcp/tier"]` 给出等级。

| 工具 | 等级 | 说明 |
| --- | --- | --- |
| `connection` | 通用 | 连接状态、服务器、目标协议（`viafabricplus`/`native`） |
| `via_protocol` | 通用 | 列出/读取/设置目标协议，已连接时报告需重连 |
| `world` | 通用 | 方块查询、按 id/`#tag` 扫描、稀有矿物查询，带总数与游标分页 |
| `entity` | 通用 | 实体列表/范围（uuid、类型、坐标）与详情 |
| `player` | 通用 | 信息、物品栏、姿态、准星目标（`screen` 模式需 GUI） |
| `chat` | 通用 | 指令/聊天发送与反馈收集 |
| `chat_history` | 通用 | 带序号的聊天日志（`hud` 来源需 GUI） |
| `input` | 通用 | W/A/S/D、跳、潜行、疾跑的完整覆盖式状态 |
| `look` | 通用 | 绝对/增量/注视点朝向 |
| `action` | 通用 | `leftClick`/`rightClick`（原版鼠标键，只用准星）、`attack`/`interactEntity`（`uuid`）、`interactBlock`（`x,y,z`、`side`、`hitX..Z`）、`vanilla` 转头、`holdUse`（必须给时长）、`release` |
| `mine` | 通用 | 原版挖掘协议原语：`start`、`auto`、`stop`、`abort`、`status` |
| `packetdebug` | 通用 | 客户端自身连接的数据包调试：`start`（in/out/click + 正则，规则同 SlimefunHelper PacketDebug）、`stop`（返回全部捕获：状态、方向、线上协议版本、包 ID、负载字节、原生包类型）、`status`。在 ViaFabricPlus 的网络一侧捕获，低版本目标下记录的是该版本的线上字节；用 [`slime-mcp-protocol/tools/decode_packets.py`](../slime-mcp-protocol/tools/decode_packets.py) 解析为协议字段（1.20.5+） |
| `gui` | GUI | 元素/槽位枚举，点击、移动、滚动、输入、按键、槽位点击、关闭 |
| `screenshot` | GUI | 原版截图，返回 PNG |
| `local_world` | GUI | 列出/进入单人存档，离开当前世界 |
| `account` | GUI | 通过 IAS 列出账号、切换会话（支持密码加密的正版账号）、添加离线账号 |
| `execute_js` | GUI | 通过 JsRunner 执行 JavaScript（需 `enableExecuteJs`），支持持久会话与超时 |
| `jsmacros` | GUI | 运行 JsMacros 宏文件或内联代码（内联需 `enableJsMacrosInlineCode`），查看/停止运行中的脚本；兼容 JsMacros CE 与原版 |
| `pathfind` | 通用 | Baritone 寻路：`status` / `goto` / `mine` / `cancel`（原 `baritone` 工具） |
| `client_command` | 通用 | 运行 Baritone（按其 `prefix` 设置，经聊天命令入口）或 SlimefunHelper（`MainCommand`）指令，返回期间的聊天输出 |
| `chat_suggestion` | 通用 | 服务器侧 Tab 补全：同 SlimefunHelper `ClientUtils.getServerCommandTabResult`（客户端命令树 + `getCompletionSuggestions`，不操作聊天框）；非命令文本补全玩家名 |
| `slimefunhelper` | GUI | SlimefunHelper 模块列表、详情、启用/禁用（设置改用 `config`） |
| `config` | 通用 | 配置协议 `GET_CONFIG` / `MODIFY_CONFIG` / `RESET_CONFIG`；命名空间 `slimefunhelper`（`<组>.<模块>.enabled`、`<组>.<模块>.settings.<路径>`） |

### 已知边界

- `world` 只能看到客户端收到的区块数据；未加载区块、反矿透替换的方块无法读取。
- `gui` 只枚举注册为 Screen children 的元素；自绘内容可能缺失。`move` 只派发 `mouseMoved`，不移动系统光标。
- 原版箱子上方有实心方块时不能打开，这是游戏规则，不是工具故障。
- `mine stop` 的结果由服务器判定；原版服务器对过早的 stop 会延迟到时间足够后再破坏。
- 账号只能在未连接世界/服务器时切换；正版账号的添加需在 IAS 界面中完成。
- MCP 输入持续期间每 tick 重新写入按键状态，会覆盖同一按键的物理键盘输入。

参见 [项目计划](plan.md) 与 [可行性调查](feasibility.md)。
