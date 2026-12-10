# MiniGameLib

全服小游戏与主城共用的核心框架库（`v1.47.0`，Paper 26.2 / Java 25）。不注册命令，由所有小游戏模块与 `HubCore` / `GameWorlds` 在编译期以 `provided` 依赖。

> **改动提醒**：任何修改 `MiniGameLib` 公共签名的发布，须同步全量构建并部署所有插件 jar（`tools/build.sh --deploy`）。

## 包结构速查（11 个包）

| 包 | 核心类 | 职责（对应不变量） |
| --- | --- | --- |
| `com.hub` | `MiniGameLibPlugin` | 启动引导：初始化 `VoiceChat`、`RoomManager`、`TickWatchdog`，注册 `SessionEvents` / `RegionEvents` / `ObservedActions`，在 `ServerLoadEvent` 打印区域汇总 |
| `com.hub.api` | `HubAPI`、`HubService`、`Contract`（`VERSION=1`）、`GameState`、`ArenaStatus`、`ArcadeBridge`、`GameTitles` | 主城对接契约、契约版本号、派对前三名上报、头衔反射桥 |
| `com.hub.session` | `GameSession`、`PlayerSessions`、`Sessions`、`SessionState`、`EndReason`、`SessionEvents`、`RegionEvents`、`SessionArbiter`、`SessionRules`、`EventKind`、`EventContext`、`GameMenu`、`ObservedActions` | 对局状态机与唯一出口（I4/I5）、玩家归属链（I1）、A/C 类统一事件分发与裁决（I3）、裁决后观察 |
| `com.hub.room` | `RoomManager`、`GameMap`、`GameMaps`、`WorldTemplate`、`McaRegionFile`、`TemplateCropper`、`RoomCreateTrace`、`RoomCreateMetrics`、`RoomContext`、`RoomBinding`、`RoomScoped`、`PartyGames`、`GameDelegation` | 多世界异步房间引擎、模板/地图加载（`templates.yml` / `maps.yml`）、按 MCA 裁切与 `.mcc` 校验、全链路耗时指标、按房状态隔离（D22）、派对委派 |
| `com.hub.region` | `ArenaRegion`、`RegionRegistry`、`Regions`、`RegionHooks` | 区域声明与重叠检测（I2）、常驻设施进出钩子 |
| `com.hub.world` | `WorldNames`、`Worlds` | 三段世界命名规范（D19：`tmpl_`/`room_`/持久）、`tpl:<模板>` 坐标编解码与动态解析 |
| `com.hub.data` | `PlayerStats` | 全服唯一战绩文件 `plugins/MiniGameLib/players.yml` 按命名空间原子读写（R2） |
| `com.hub.diagnostics` | `Failures`、`TickWatchdog` | 被捕获异常登记（R3）与主线程 >200ms 卡顿采样及窗口峰值 tick（`maxTickMs`），供 `/hub doctor` 与 `RoomCreateMetrics` 查询 |
| `com.hub.event` | `NoteRecorder` | 管理员音符盒录制通道（非玩法监听） |
| `com.hub.util` | `WaitCountdown`、`ReadyItems`、`StartCountdown`、`SetupMode`、`LiveSidebar`、`SpectatorHud`、`Titles`、`Top3`、`Chat` | 等待倒计时（D20/D21）、准备道具、3-2-1 倒计时、建场辅助、侧边栏与消息工具 |
| `com.hub.voice` | `VoiceChat`、`SvcBackend` | Simple Voice Chat 分组语音频道隔离 |

## 持久化与数据目录（`plugins/MiniGameLib/`）

| 文件 | 作用 |
| --- | --- |
| `players.yml` | 全服唯一玩家战绩记录（[玩家记录.md](../docs/玩家记录.md)） |
| `templates.yml` | 模板世界清单、房间配额（`max-rooms`、`max-per-game`、`idle-seconds`）与复制配置（`copy.concurrency`、`copy.mode`、`copy.reflink`、`copy.default-buffer-blocks`） |
| `maps.yml` | 全部房间化游戏的地图定义（入口、模板列表、区域、规则与可选 `crop` MCA 裁切配置） |

## 构建与离线自检

```bash
# 全量构建并同步 vendor 副本到 服务器小游戏插件/libs/m2/
tools/build.sh --deploy

# 离线框架逻辑自检（状态机 / RoomContext / RoomScoped / 契约 + 事件桥接）
tools/selfcheck.sh
```

详细接入方式见 [游戏插件接入指南.md](../docs/游戏插件接入指南.md)。
