# AnvilBattle（铁砧掘战）

> 房间化派对子游戏（`v1.8.0`，key `anvilbattle`，接入 `GameSession` + `RoomManager`，0 `@EventHandler`）。

## 玩法规则

- 悬空平台上定时掉落铁砧，落地取消方块生成并砸穿下方实体方块（默认砸 1 格，可配 `break-radius`/`break-depth`），随后继续下钻 `fall-after-break-seconds`（默认 2s）再消失；基岩、屏障与液体不破坏。
- 每波落砧量随时间按 `anvil.ramp.*` 递增；另带「玩家头顶定向落砧」机制（`anvil.player-target.*`），玩家每躲过一波概率累加、命中后重置，定向砧与随机砧共享每波总量。
- 被铁砧砸中或跌落至 `void-y` 以下淘汰转旁观，其余伤害一律取消；最后存活者（或时间到时仍存活者并列）获胜，按淘汰倒序补足前三名，记入 `players.yml`（`games.anvilbattle`）并上报 `ArcadeBridge`。

## 命令（`/anvil`，别名 `/ab`、`/anvilbattle`）

- 玩家：`join`、`leave`、`list`、`stats [玩家]`、`help`
- 管理员（`anvil.admin` / OP）：`setpos1`、`setpos2`、`setlobby`、`addspawn`、`clearspawns`、`genspawns [数量]`、`setvoid [Y]`、`sety [Y]`（0 为自动高度）、`save`、`start`、`stop`、`reload`、`stats reset`

## 架构与关键文件

- 运行模式：经 `AnvilBattleRooms` + `AnvilBattleSession` 按房间隔离（D22），模板坐标使用 `tpl:` 令牌，房间对局结束后自动销毁副本（无需担心崩服留坑）。

| 职责 | 文件 |
| --- | --- |
| 多房路由 / 会话与事件处理 | `AnvilBattleRooms.java`、`AnvilBattleSession.java` |
| 落砧、定向概率、破坏与结算 | `AnvilBattleManager.java` |
| 场地范围、顶层方块检测与出生点 | `AnvilBattleArena.java` |
| 命令与补全 | `AnvilBattleCommand.java` |
| 配置与元数据 | `src/main/resources/config.yml`、`plugin.yml` |

## 建场与配置要点

- 平台上方须露天（不可有屋顶），`void-y` 须低于平台底部；使用 `/anvil genspawns` 自动在非空气/非液体列顶生成出生点。
- 主要配置段：`min-players` / `max-players` / `game-seconds`、`anvil.{interval-seconds,amount,spawn-height,break-radius,break-depth,fall-after-break-seconds}`、`anvil.ramp.*`、`anvil.player-target.*`、`arena.*`。
