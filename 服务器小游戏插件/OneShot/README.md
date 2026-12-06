# OneShot（One Shot）

> 房间化派对子游戏（`v1.9.0`，key `oneshot`，接入 `GameSession` + `RoomManager`，0 `@EventHandler`）。

## 玩法规则

- 每人开局获得无限耐久木剑、无限耐久弓与 **1 支箭**，以及永久夜视（淘汰后旁观仍保留，结算清除）；射出的箭命中玩家**一箭秒杀**且不可拾取。
- 任意击杀（弓箭、木剑或将对手打落台面在 `kill-credit-seconds` 内摔死/坠虚空）均立刻补回 1 支箭（上限 1 支）。
- 剩余 `glow-at-seconds`（默认 60s）时全体存活者自动发光；最后存活者第一名，按淘汰倒序补足前三，写入 `players.yml`（`games.oneshot`）并上报 `ArcadeBridge`。

## 命令（`/oneshot`，别名 `/os`、`/one`）

- 玩家：`join`、`leave`、`list`、`stats [玩家]`、`help`
- 管理员（`oneshot.admin` / OP）：`build [半径] [台高]`（一键建圆形石台）、`pos1` / `pos2`（手动框选立体地图，自动扫描最低/最高方块）、`setlobby`、`addspawn`、`clearspawns`、`genspawns [数量]`、`save`、`start`、`stop`、`reload`、`stats reset`

## 架构与关键文件

- 运行模式：经 `OneShotRooms` + `OneShotSession` 按房间隔离（D22），战斗与一箭秒杀裁决走框架事件分发（0 `@EventHandler`）。

| 职责 | 文件 |
| --- | --- |
| 多房路由 / 会话与战斗/射箭裁决 | `OneShotRooms.java`、`OneShotSession.java` |
| 击杀补箭、掉落归属、发光与结算 | `OneShotManager.java` |
| 圆形/手动选区与出生点 | `OneShotArena.java` |
| 命令与配置 | `OneShotCommand.java`、`src/main/resources/config.yml` |

## 配置要点（`plugins/OneShot/config.yml`）

- `min-players`、`max-players`、`game-seconds`（600）、`kill-credit-seconds`（10）、`glow-at-seconds`（60）、`night-vision`
- `items.{sword,bow,arrow}`、`sidebar.*`、`arena.*`（`tpl:mini_games`；若需独立模板世界请用 `/gw create template <名>`）。
