# JumpFill（跳水填格）

> 房间化派对子游戏（`v1.8.0`，key `jumpfill`，接入 `GameSession` + `RoomManager`，0 `@EventHandler`）。

## 玩法规则

- 最多 16 名玩家各分配一种颜色，从固定高台出发点跳入一格高的水池：落水处的静水格会变为该玩家颜色的彩色混凝土并 `+1` 分；跳偏则无分并自动传回高台。
- 对局中玩家隐身 + 发光轮廓且通过队伍 `jumpfill_hide` 隐藏头顶名牌与碰撞（不挡视线），结束时自动恢复并刷新 `PlayerTitles` 头顶头衔。
- 整片水域填满或 `game-seconds`（默认 180s）归零时按得分结算，冠军写入 `players.yml`（`games.jumpfill.firsts`）并上报 `ArcadeBridge`。

## 命令（`/jump`，别名 `/jf`、`/jumpfill`）

- 玩家：`join`、`leave`、`list`、`stats [玩家]`、`help`
- 管理员（`jumpfill.admin` / OP）：`setwater <1|2>`（两角 Y 必须相同）、`addstart`、`clearstarts`、`setlobby`、`save`、`start`、`stop`、`reload`

## 架构与关键文件

- 运行模式：经 `JumpFillRooms` + `JumpFillSession` 按房间隔离（D22），水域快照按世界名独立保存，0 `@EventHandler`。

| 职责 | 文件 |
| --- | --- |
| 多房路由 / 会话与落水/水流事件 | `JumpFillRooms.java`、`JumpFillSession.java` |
| 计分、跳台分配、走下提醒与结算 | `JumpFillManager.java` |
| 水域选区、快照与状态备份 | `JumpFillArena.java`、`PlayerState.java` |
| 命令与配置 | `JumpFillCommand.java`、`src/main/resources/config.yml` |

## 建场与配置要点

- 水域必须严格为 1 格高（两角 Y 不同会拒绝保存），且不可为 `0×0`；
- 主要配置：`min-players`、`max-players`（上限 16）、`game-seconds`、`respawn-delay-ticks`、`end-delay-ticks`、`arena.*`（`tpl:mini_games`）。
