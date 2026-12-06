# FireJumper（跃火者）

> 房间化派对子游戏（`v1.9.0`，key `firejumper`，接入 `GameSession` + `RoomManager`，0 `@EventHandler`）。

## 玩法规则

- 玩家在平台上获得无限时长 **跳跃提升 II**（滞空 ~0.80s、最高 ~2.52 格），逐轮躲避横扫平台的火焰粒子线墙；脚部低于 `ground-y + line-height` 且进入线判定带，或跑出场地 / 跌落平台即淘汰转旁观。
- 随轮次解锁多种火线组合（`line-types`：1–9 轮 `normal` 单线、5–9 轮 `triple-slow` 三连慢线、10+ 轮 `fast` 疾速线与 `quad` 四连线）。
- 仅剩 1 人或 `game-seconds`（默认 180s）到点结算（多人存活并列获胜），写入 `players.yml`（`games.firejumper.firsts`）并上报 `ArcadeBridge`。管理员可单人 `/fj start` 测试（不记战绩）。

## 命令（`/firejumper`，别名 `/fj`）

- 玩家：`join`、`leave`、`list`、`help`
- 管理员（`firejumper.admin` / OP）：`pos1`、`pos2`、`setlobby`、`setspawn`、`addspawn`、`clearspawns`、`setground [Y]`、`setdirection <x+|x-|z+|z->`、`setlength <格|auto>`、`setrange <格|auto>`、`setlineheight <格>`、`save`、`start`、`stop`、`reload`、`debug`

## 架构与关键文件

- 运行模式：经 `FireJumperRooms` + `FireJumperSession` 按房间隔离（D22），模板坐标使用 `tpl:` 令牌，0 `@EventHandler`。

| 职责 | 文件 |
| --- | --- |
| 多房路由 / 会话与框架事件 | `FireJumperRooms.java`、`FireJumperSession.java` |
| 轮次、火线推进、碰撞判定与结算 | `FireJumperManager.java` |
| 场地范围、方向与参数 | `FireJumperArena.java` |
| 命令与配置 | `FireJumperCommand.java`、`src/main/resources/config.yml` |

## 配置要点（`plugins/FireJumper/config.yml`）

- 场地与节奏：`game-seconds`、`jump-boost-level`、`out-of-bounds-eliminate`、`round-gap-min/max-seconds`、`line-types`、`particles.*`（逐玩家发包，不受 32 格视距限制）。
- 排查看不见火线时用 `/fj debug` 核对 `ground-y` 是否与站立脚部高度一致。
