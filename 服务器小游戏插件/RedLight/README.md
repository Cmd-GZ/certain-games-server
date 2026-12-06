# RedLight（一二三木头人）

> 房间化派对子游戏（`v1.1.0`，key `redlight`，接入 `GameSession` + `RoomManager`，0 `@EventHandler`）。

## 玩法规则

- 玩家从起跑点冲向终点线，循环经历 **自由移动（5–12s）→ 回头倒数（2–5s 随机 Title，期间可动）→ 静止检测（3–8s 随机）**；静止期间每 tick 比对坐标快照，位移超过 `move-threshold`（0.02 格）即淘汰转旁观（原地转头不算移动）。
- 默认禁用疾跑（将饱食度锁定在 6）并开启水平移动惯性（松手自然滑行，需提前松键刹停）；对局内通过计分板队伍关闭玩家碰撞。
- 前 `finish-slots`（默认 3）名越过终点线或超时结算，仅到达终点者上报名次至 `ArcadeBridge` 与 `players.yml`（`games.redlight`）。

## 命令（`/redlight`，别名 `/rl`、`/woodenman`）

- 玩家：`join`、`leave`、`list`、`help`
- 管理员（`redlight.admin` / OP）：`pos1`、`pos2`、`setspawn`、`addspawn`、`clearspawns`、`setfinish`（自动判定轴向与方向）、`setlobby`、`setground [Y]`、`setcountdown <最小> [最大]`、`save`、`start`、`stop`、`reload`、`debug`

## 架构与关键文件

- 运行模式：经 `RedLightSession` 按房间隔离，0 `@EventHandler`，支持单局套壳与街机派对并发。

| 职责 | 文件 |
| --- | --- |
| 框架会话与移动/保护事件 | `RedLightSession.java` |
| 阶段调度、惯性滑行、静止判定与结算 | `RedLightManager.java` |
| 场地、终点平面与出生点 | `RedLightArena.java` |
| 命令与配置 | `RedLightCommand.java`、`src/main/resources/config.yml` |

## 配置要点（`plugins/RedLight/config.yml`）

- `game-seconds`（180）、`finish-slots`（3）、`fall-limit`（10）
- `check.{countdown-min/max-seconds,interval-min/max-seconds,duration-min/max-seconds,move-threshold}`
- `movement.{inertia,strength,min-speed,disable-sprint}`、`arena.*`（`tpl:mini_games`）
