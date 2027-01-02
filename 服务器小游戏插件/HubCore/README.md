# HubCore

主城与全局调度中枢插件（`v1.37.3`，Paper 26.2 / Java 25）。负责大厅状态重置、指南针主菜单与选房 GUI、游戏注册表与目录审计、统一 Tab 列表、观战系统，以及 `/hub` 高层房间控制面。

## 主城建造保护

`LobbyProtection` 按目标方块所在世界判断。`lobby.world` 内非 OP 不能拆放方块、使用水桶或岩浆桶改变地形、点火或踩坏耕地。OP 保留建造能力。搭路练习选手在本人当前路线内的拆放仍由练习插件判定，旁观者没有此例外。

## 核心源码索引

| 类 | 职责 |
| --- | --- |
| `HubCorePlugin` | 入口与 `/hub`、`/tppos` 命令分发、Tab 补全 |
| `HubManager` | 实现 `HubService` 并注册到 `HubAPI`；管理大厅传送、菜单触发、观战、Tab 刷新与状态表 |
| `GameRegistry` | 扫描 `config.yml`、`plugins/*.jar`（`minigame-game` / `minigame:`）与运行时注册，归一化游戏键与显示名（R1） |
| `GameCatalog` | 合并 `plugin.yml` / `maps.yml` / `games.yml` / `ArcadeParty/config.yml` 的只读目录视图与漂移审计 |
| `MenuLayout` / `MenuEditor` | 主菜单与子菜单渲染、OP 在线编辑、开服 40 tick 自动派生游戏入口（`ensureDerivedGameEntries`） |
| `RoomGui` | 选房 GUI（房间列表 9×3 + 选图页 9×6 + 管理员动作页 `Mode.ROOM_ACTIONS`，异步建房与断线回滚） |
| `RoomActions` | 统一进房实现（归属/并发校验 → `getChunkAtAsyncUrgently` 异步预加载入口区块，传送前重查可取消令牌 → 观战/上下文绑定 → 派发 `join-command` → 会话绑定与全链路计时） |
| `HubListener` | 主城进服、指南针/回主城时钟交互、背包保护与主城基础规则（框架自身，I3 豁免） |
| `TabLayout` | Tab 页眉页脚动画与在线游戏分区渲染 |

## 命令一览

### `/hub`（别名 `/lobby`、`/spawn`）

| 命令 | 权限 | 说明 |
| --- | --- | --- |
| `/hub` | 全员 | 退出当前对局/观战并传送回主城，重置状态并发放指南针 |
| `/hub menu` | 全员 | 打开主城游戏菜单 |
| `/hub join <房间>` | 全员 | 加入指定房间（运行中自动观战） |
| `/hub create <游戏\|arcadeparty:子游戏> <地图> [房间名]` | 全员 | 按 `maps.yml` 创建新房间（派对子游戏自动套壳 `flow: single`） |
| `/hub item [玩家]` | 全员（他人需 `hub.admin`） | 补发「回主城」时钟道具（PDC `gamehub:hub-item`） |
| `/hub games` | 全员 | 查看全部已注册游戏（显示名与 ID） |
| `/hub start <房间>` / `/hub stop <房间>` | `hub.admin` | 统一驱动房间开局（自动补齐房内未入会话玩家）/ 停局 |
| `/hub room [list\|gui\|maps\|templates\|actions\|info\|create\|delete\|metrics\|copy] ...` | `hub.admin` | 房间引擎查询、建房耗时统计、复制模式查看/切换、GUI 调试与强制创建/删除 |
| `/hub doctor` | `hub.admin` | 全服只读体检（插件/异常/战绩/区域/对局/裁决/归属审计/卡顿/房间与目录/契约/内存/世界规则） |
| `/hub menu <edit\|set\|move\|name\|lore\|del\|action\|rows\|title\|reset\|help> ...` | `hub.admin` | 可视化与命令行菜单编辑 |
| `/hub set` / `/hub lock` / `/hub reload` | `hub.admin` | 设置主城出生点 / 切换主城锁背包 / 重载配置与注册表 |
| `/hub arena <desc\|info> <游戏> <场地> [文本\|clear]` | `hub.admin` | 查看或设置场地介绍文本 |
| `/hub players [页码]` | `hub.admin` | 分页查看历史与在线玩家列表 |

### `/tppos <x> <y> <z>`

权限 `hub.tppos`（默认全员），仅允许在主城世界内按坐标传送。

## 配置文件（`plugins/HubCore/`）

- `config.yml`：主城出生点、指南针物品、菜单布局（`menu`）、Tab 动画与分区设置；
- `games.yml`：各游戏键对应的 `join-command` / `start-command` / `stop-command`（支持 `{arena}` / `{room}`）及可选 `menu-command`（如 `superniuma` → `sn menu`、`liarbar` → `liarbar join`）。

玩家交互全流程详见 [玩家可见流程.md](../docs/玩家可见流程.md)。
