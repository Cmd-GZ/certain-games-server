# SeatGrab（抢位占座）

> 房间化派对子游戏（`v1.2.0`，key `seatgrab`，接入 `GameSession` + `RoomManager`，0 `@EventHandler`）。

## 玩法规则

- 固定回合（默认 4 回合：大一～大四，最多 6 回合）积分制抢座小游戏：场地内预先摆放展示框，按到「讲台正面线」的垂直距离分排（默认第一排 ≤6 格 1 座 +5 分、第二排 ≤12 格 3 座 +3 分、其余 5 座 +1 分），非座位框随机填充占位道具。
- 每回合发放玩家专属颜色「背包」与 0 伤害「击退笔」（末地烛，左右键均施加击退）：右键空座位框放入背包即占座（发光显示）；空手右键他人框内背包可偷走并锁在手中，按住右键在经验条蓄力后扔远（被击退笔打中则原地掉落，仅失主可拾回）。
- 回合结束时已占座者按排加分，未占座者不淘汰（触发纯视觉爆炸，本回合 0 分）；全部回合结束按总积分排前三（同分并列），写入 `players.yml`（`games.seatgrab`）并上报 `ArcadeBridge`。

## 命令（`/seatgrab`，别名 `/sg`、`/grabseat`、`/chair`）

- 玩家：`join`、`leave`、`list`、`help`
- 管理员（`seatgrab.admin` / OP）：`pos1`、`pos2`、`setlobby`、`setpodium [x|z]`、`setspawn`、`addspawn`、`clearspawns`、`save`、`start`、`stop`、`reload`、`frames`（查看扫描到的展示框数）、`debug`

## 架构与关键文件

- 运行模式：经 `SeatGrabSession` 按房间隔离，0 `@EventHandler`，支持单局与街机派对并发。

| 职责 | 文件 |
| --- | --- |
| 框架会话与展示框/偷包/击退事件 | `SeatGrabSession.java` |
| 回合调度、分排计分、蓄力投掷与结算 | `SeatGrabManager.java` |
| 讲台线、展示框扫描与出生点 | `SeatGrabArena.java` |
| 命令与配置 | `SeatGrabCommand.java`、`src/main/resources/config.yml` |

## 配置要点（`plugins/SeatGrab/config.yml`）

- `round-seconds`（45）、`rounds.{total,names,subtitles}`、`score.rows`、`placeholder-items`
- `pen.*`、`charge.*`、`steal.block-when-seated`、`arena.{pos1,pos2,lobby,podium,podium-axis,spawns,ground-y,scan-height}`（`tpl:mini_games`）
