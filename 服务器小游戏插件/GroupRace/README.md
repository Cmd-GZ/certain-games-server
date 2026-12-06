# GroupRace（群友竞速赛）

> 房间化派对子游戏（`v1.10.0`，key `grouprace`，接入 `GameSession` + `RoomManager`，0 `@EventHandler`）。

## 玩法规则

- 骑乘自动前进的飞猪沿空中赛道穿过竖直方块圆环：视角水平朝向控制方向，**空格上升、下蹲下降**（下蹲不会下猪）；穿过每个普通圆环 `+1` 分（每人每环只计一次），穿过终点圆环完成比赛。
- 默认开启自动赛道（`ring.auto.enabled: true`），每局在起跑点与终点环之间动态生成普通环，仅需预先摆放一个终点环。
- 超过一半玩家到达终点时剩余时间缩至 `finish-short-seconds`（默认 20s）；飞出 `pos1/pos2` 水平范围自动传回最后穿过的圆环中心并面朝下一环。
- 结算按分数 → 先到终点 → 最后圆环序号排名，播报冠亚季军并上报 `ArcadeBridge`；等待期支持骑乘受重力约束的普通猪。

## 命令（`/race`，别名 `/gr`）

- 玩家：`join`、`leave`、`list`、`help`
- 管理员（`race.admin` / OP）：`start`、`stop`、`setlobby`、`setstart`（面朝第一环）、`pos1`、`pos2`、`addring`、`addfinish`（必须最后）、`clearrings`、`listrings`、`save`、`reload`

## 架构与关键文件

- 运行模式：经 `GroupRaceRooms` + `GroupRaceSession` 按房间隔离（D22），输入/下猪拦截/保护全部走框架事件派发（0 `@EventHandler`）。

| 职责 | 文件 |
| --- | --- |
| 多房路由 / 会话与事件接入 | `GroupRaceRooms.java`、`GroupRaceSession.java` |
| 飞猪速度驱动、穿环判定、自动赛道与排名 | `GroupRaceManager.java` |
| 圆环生成/清理与场地模型 | `GroupRaceRing.java`、`GroupRaceArena.java` |
| 命令与配置 | `GroupRaceCommand.java`、`src/main/resources/config.yml` |

## 技术与配置要点

- 飞猪必须保持 `AI=true` + `setAware(false)`（Paper 下 `NoAI` 会冻结速度物理），升降依赖 Paper `PlayerInputEvent` 与下蹲事件兜底；
- `invisible-glowing: true` 时玩家隐身不发光、飞猪保持可见且发光；
- 主要配置：`pig.{speed,inertia,ascend-speed,descend-speed,start-spread}`、`ring.{radius,material,finish-material,auto.*}`、`lobby-pig.*`。
