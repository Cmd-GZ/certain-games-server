# LandClaim（battlefield 1 (占地1)）

> 房间化派对子游戏（`v1.8.0`，key `landclaim`，显示名 `battlefield 1 (占地1)`，接入 `GameSession` + `RoomManager`，0 `@EventHandler`）。

## 玩法规则

- 最多 16 名玩家各分配一种羊毛颜色，手持「划地锄」在圆形草方块场地内抢占领地（冒险模式、免伤免饥饿）。
- 首次右键可占领场地内任意准星指向的地面格；此后只能占领与己方已有羊毛曼哈顿距离 `≤ claim-radius`（默认 `1`，即前后左右相邻）的空地，不可覆盖已有颜色的格子。
- 动作栏实时显示剩余时间、个人占地数与全场剩余格数；铺满场地或 `game-seconds`（默认 300s）结束时按占地数排冠亚季军，写入 `players.yml`（`games.landclaim.firsts`）并上报 `ArcadeBridge`。

## 命令（`/land`，别名 `/lc`、`/landclaim`）

- 玩家：`join`、`leave`、`list`、`stats [玩家]`、`help`
- 管理员（`landclaim.admin` / OP）：`setcenter`、`setradius <1-128>`、`generate`（铺圆形草坪）、`genspawns <1-16>`、`addspawn`、`clearspawns`、`setlobby`、`save`、`start`、`stop`、`reload`

## 架构与关键文件

- 运行模式：经 `LandClaimRooms` + `LandClaimSession` 按房间隔离（D22），0 `@EventHandler`；每局开局与结束自动 `resetFloor()`。

| 职责 | 文件 |
| --- | --- |
| 多房路由 / 会话与锄头交互事件 | `LandClaimRooms.java`、`LandClaimSession.java` |
| 占地校验、计分、倒计时与结算 | `LandClaimManager.java` |
| 圆形场地生成、出生点与玩家状态 | `LandClaimArena.java`、`PlayerState.java` |
| 命令与配置 | `LandClaimCommand.java`、`src/main/resources/config.yml` |

## 配置要点（`plugins/LandClaim/config.yml`）

- `min-players`、`max-players`（上限 16）、`game-seconds`、`claim-radius`（默认 1）、`floor-block`、`clear-height`、`wait-items.*`、`arena.*`（`tpl:mini_games`）。
