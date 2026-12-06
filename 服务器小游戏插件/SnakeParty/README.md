# SnakeParty（蛇行派对）

> 房间化派对子游戏（`v1.12.0`，key `snakeparty`，接入 `GameSession` + `RoomManager`，0 `@EventHandler`）。

## 玩法规则

- 方形平台内所有玩家按鼠标水平朝向自动前进（禁止跳跃与原版疾跑），身后留下己方颜色染色玻璃板形成实体墙；离开该格 `≥ plate.place-distance`（1.2 格）才生成且斜走自动补拐角，存活时间随对局推进递增（3s → 上限 45s）。
- 经验条作为体力条：按住 `W` 消耗体力加速（1.7×），空体力按 `W` 为 1.15×，松开恢复；开局 45s 后世界边界线性收缩。
- 撞击任何玻璃板（含自己的）、撞墙或出界淘汰转旁观（遗留玻璃板继续阻挡）；最后 1 人或超时并列获胜，前三名写入 `players.yml`（`games.snakeparty`）并上报 `ArcadeBridge`。

## 命令（`/snake`，别名 `/snakeparty`）

- 玩家：`join`、`leave`、`list`、`stats [玩家]`、`help`
- 管理员（`snake.admin` / OP）：`setarena <半径>`（自动铺方形双层平台）、`setarea <半径>`（仅划范围不改方块）、`setlobby`、`addspawn`、`clearspawns`、`genspawns [数量]`（沿内圈切线生成）、`save`、`start`、`stop`、`reload`、`stats reset`

## 架构与关键文件

- 运行模式：经 `SnakePartyRooms` + `SnakePartySession` 按房间隔离（D22），0 `@EventHandler`；世界边界备份/还原自动托管。

| 职责 | 文件 |
| --- | --- |
| 多房路由 / 会话与移动/保护事件 | `SnakePartyRooms.java`、`SnakePartySession.java` |
| 自动前进、体力、玻璃板轨迹、缩圈与结算 | `SnakePartyManager.java` |
| 方形范围、铺平台与切线出生点 | `SnakePartyArena.java` |
| 命令与配置 | `SnakePartyCommand.java`、`src/main/resources/config.yml` |

## 配置要点（`plugins/SnakeParty/config.yml`）

- `movement.{speed,boost-multiplier,empty-w-multiplier}`、`stamina.*`
- `plate.{lifetime-seconds,lifetime-growth-ms-per-second,max-lifetime-seconds,place-distance,colors}`
- `shrink.{enabled,start-seconds,duration-seconds,min-radius,world-border,border-margin}`、`arena.*`（`tpl:mini_games`）
