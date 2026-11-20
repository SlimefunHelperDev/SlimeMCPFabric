# 项目进度

更新日期：2026-11-19（第三次修订）

## 当前阶段

阶段 1–4 完成：20 个工具（含四个模组桥）已实现并在 `runClient` 中验证；协议标准文档见 [slime-mcp-protocol/protocol.md](../slime-mcp-protocol/protocol.md)。

## 已完成

- [x] 规划文档：[项目计划](plan.md)、[可行性调查](feasibility.md)、[README](readme.md)。
- [x] 版本基线：MC 1.21.11、Yarn 1.21.11+build.5、Loader 0.18.4、Fabric API 0.141.3、Java 21、Loom 1.15。
- [x] 自实现 MCP Streamable HTTP 服务（JDK `HttpServer` + Gson，无额外依赖）：协议版本协商、`Mcp-Session-Id`、Host/Origin 校验、可选 Bearer token、端口冲突报错、就绪/失败日志、退出时关闭。
- [x] `connection`、`via_protocol`（反射适配三代 ViaFabricPlus API）。
- [x] `world`（block / scan / ores，跨 tick 分片扫描、计数与游标分页）、`entity`、`player`。
- [x] `chat`（指令/聊天分派 + 反馈收集）、`input`（完整覆盖、定时、GUI/卸载世界释放）、`look`。
- [x] `action`（点击与 holdUse，holdUse 必须指定时长）、`gui`、`chat_history`、`screenshot`。
- [x] `mine`：以原版挖掘协议实现 `start` / `auto` / `stop` / `abort` / `status`，替换原 `holdAttack`。
- [x] `local_world`：列出、进入已有单人存档，离开当前世界。
- [x] `account`：接入 IAS 切换账号（离线账号、正版账号含密码加密存储），仅 Fabric。
- [x] 新建前置模组 **JsRunner**（`../JsRunner`）：沿用 JsMacros 的 Graal JS 驱动，不含 JsMacros helper；`execute_js` 改为 JsRunner 桥。
- [x] `jsmacros` 桥：仿照 SlimefunHelper 的 `jsApi.JsMacrosBridge`，按安装的模组选择 JsMacros CE 或原版 JsMacros（1.9.x / 2.0）实现。
- [x] `baritone` 桥与 `slimefunhelper` 桥。
- [x] `packetdebug`：in/out/click 捕获，正则规则同 SlimefunHelper PacketDebug；在客户端连接的 netty 管道、ViaFabricPlus 的网络一侧捕获线上帧，只装在客户端一侧连接上；时间用 `System.nanoTime`；归为通用等级。
- [x] [`slime-mcp-protocol/tools/decode_packets.py`](../slime-mcp-protocol/tools/decode_packets.py)：用 minecraft-data + protolib 把捕获的字节解析成 1.20.5+ 各版本的协议字段（不自行实现协议）。
- [x] 实现 slime-mcp 协议号 1（`McpServer.SLIME_MCP_PROTOCOL`，经 `initialize` / `tools/list` 的 `_meta["slime-mcp/protocol"]` 报告）；协议与测试工具包移至 [slime-mcp-protocol](../slime-mcp-protocol)，由 git 追踪。
- [x] 工具等级标记（`_meta["controller-mcp/tier"]`：core / gui）与协议标准文档 [slime-mcp-protocol/protocol.md](../slime-mcp-protocol/protocol.md)、[slime-mcp-protocol/tools-schema.json](../slime-mcp-protocol/tools-schema.json)。

## 验证记录（2026-11-19，runClient，单人世界）

| 项 | 结果 |
| --- | --- |
| MCP 握手 / tools/list / 错误 Host（403）/ 未知 session（404） | 通过 |
| 标题界面通过 `gui` 点击进入并创建世界 | 通过 |
| `chat` 指令反馈（`/time set day` → "Set the time to 1000"） | 通过 |
| `input` 前进+疾跑 1500 ms：位移约 5 格后自动释放；空调用立即覆盖释放 | 通过 |
| `look` + `world block` 读取准星方块 | 通过 |
| `mine start` → 等待估计 tick → `mine stop`：服务器接受，方块破坏 | 通过（2026-11-19 修订后） |
| 过早 `mine stop`：原版服务器延迟破坏（0 ms 时仍为石头，1 s 后为空气） | 符合原版 |
| `mine auto waitMillis`：6 tick 挖掉石头；`auto` 后 `abort`：方块保留 | 通过 |
| `local_world` list / join / leave；已加载世界时 join 被拒 | 通过 |
| `account` addOffline / login 离线账号，进入世界后玩家名变化；世界中切换被拒 | 通过 |
| `via_protocol` 在 ViaFabricPlus 4.4.5 下 list（92 个）/ 按名称与协议号 set / 已连接时 requiresReconnect | 通过 |
| `world scan` / `ores` 计数与第二页游标 | 通过 |
| `entity range` / `detail` | 通过 |
| `screenshot` 缩放后返回 PNG image 内容 | 通过 |
| 木桶容器：`rightClick` 打开、`gui list` 槽位、`slotClick QUICK_MOVE` 移动物品；界面打开时 `input` 被拒 | 通过 |
| `execute_js`（JsRunner）：值转换、输出、`Java.type`、错误位置、超时、持久会话、线程选择 | 通过 |
| `jsmacros`（CE 2.0.0）：内联/宏文件、`Chat.log` 回传、错误、越界拒绝、contexts/stop；与 JsRunner 共存 | 通过 |
| `baritone`：goto 到达、command 反馈、cancel | 通过 |
| `slimefunhelper`：list/get/enable/disable/set 与非法值拒绝 | 通过 |
| `packetdebug` 单人：无集成服务端重复捕获；login/configuration/play 全程；负载按协议手工解码一致 | 通过 |
| `packetdebug` 经 ViaFabricPlus 1.20.5 连接本地服务器：线上帧为 1.20.5 编号与布局 | 通过 |
| `decode_packets.py`：单人 5550/5553、ViaFabricPlus 1.20.5 下除截断区块包外 2 个失败（均为 minecraft-data 定义缺口） | 通过 |
| 原版 JsMacros（xyz）运行时 | **未验证**（无 1.21.11 构建；已用 javap 对照 1.9.3 jar 核对全部引用成员） |
| IAS 正版账号登录（含密码加密账号） | **未验证**（无正版测试账号） |
| 已连接多人服务器 | **未验证** |

## 下一步

- [ ] 在旧版 ViaFabricPlus 上验证 `protocoltranslator` / `legacy` 适配器。
- [ ] 用正版账号验证 `account login`（硬件加密与密码加密两种存储）。
- [ ] 多人服务器联调（含断线、重连、切换维度时的输入与扫描行为）。
- [ ] 视需求确认 MCP 2026-07-28 协议版本的变化并决定是否支持。
- [ ] 在原版 JsMacros（1.21.11 构建）上运行时验证 `JsMacrosXyz`。

## 待确认的技术点

- 已连接时切换 ViaFabricPlus 协议的实际生效方式。
- 第三方 GUI 的自绘元素无法通过 children 枚举。
- 正式安装（intermediary）下脚本需使用 `class_XXXX` 名；如需 Yarn 名映射需另行提供。
