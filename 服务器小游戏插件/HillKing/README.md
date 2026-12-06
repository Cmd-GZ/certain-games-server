# HillKing（高台之王）

> 房间化派对子游戏 & D21 主持人流程试点（`v2.2.0`，key `hillking`，接入 `GameSession` + `RoomManager`，0 `@EventHandler`）。

## 玩法规则

- 玩家站在圆形红色羊毛高台上每秒 `+1` 分；手持附魔击退的「咸鱼」（默认 `COD` 击退 II）互拍，命中只击退不掉血。
- 掉下高台后**留在下面、不会自动传回台上**（掉台期间不得分，需自行回到高台）；仅跌入虚空时送回等待点。
- 限时 `game-seconds`（默认 60s）结束按分数排前三（同分并列），分别 `+3/+2/+1` 积分写入 `players.yml`（`games.hillking`）并上报 `ArcadeBridge`。
- 支持 **D21 主持人等待流程**（`flow: host`）：最早加入者为主持人，300s 超时未开局踢出主持人并顺延，OP 加入自动接管主持权（详见 [房间流程.md](../docs/房间流程.md)）。

## 命令（`/hill`，别名 `/king`、`/koth`、`/hillking`）

- 玩家：`join`、`leave`、`list`、`stats [玩家]`、`help`
- 管理员（`hill.admin` / OP）：`build [半径] [台高]`（一键清旧台 + 铺圆形羊毛高台与石头底座 + 生成出生点 + 保存）、`setlobby`、`addspawn`、`clearspawns`、`genspawns [数量]`、`save`、`start`、`stop`、`reload`、`stats reset`

## 架构与关键文件

- 运行模式：经 `HillKingRooms` + `HillKingSession` 按房间隔离（D22），模板坐标使用 `tpl:mini_games` 令牌，全部事件由框架裁决（0 `@EventHandler`）。

| 职责 | 文件 |
| --- | --- |
| 多房路由 / 会话与事件裁决 | `HillKingRooms.java`、`HillKingSession.java` |
| 计分、咸鱼击退、主持人流程与结算 | `HillKingManager.java` |
| 圆形高台生成、范围与出生点 | `HillKingArena.java` |
| 命令与配置 | `HillKingCommand.java`、`src/main/resources/config.yml` |

## 配置要点（`plugins/HillKing/config.yml`）

- `flow`（`host` / 上游默认）、`min-players`、`max-players`、`game-seconds`、`points-per-second`
- `fish.{material,name,lore,knockback-level,horizontal-per-level,vertical-per-level,cooldown-seconds}`
- `sidebar.*`、`arena.{radius,height,depth,platform-material,base-material,lobby,spawns}`
