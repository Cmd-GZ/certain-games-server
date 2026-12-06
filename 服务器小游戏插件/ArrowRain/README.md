# ArrowRain（万箭齐发）

> 房间化派对子游戏（`v1.11.0`，key `arrowrain`，接入 `GameSession` + `RoomManager`，0 `@EventHandler`）。

## 玩法规则

- 平整露天平台内，每回合依次经历 **找掩体（3s）→ 箭雨（10s）→ 休息（3s）**；场地内随机刷新橡木半砖掩体（默认离地 2 格），数量随回合递减（8 → 最低 1）。
- 箭雨期间对未站在半砖正下方的玩家头顶定点落箭，并辅以随机装饰箭；每 tick 自检下落箭与玩家距离判定命中，箭落地不可拾取、回合末清除。
- 默认第 10 回合（`round.pvp-start-round`）开放 PvP；局内通过计分板队伍关闭玩家碰撞。中箭或阵亡转旁观，最后存活者获胜，写入 `players.yml`（`games.arrowrain.firsts`）并上报 `ArcadeBridge`。

## 命令（`/arrowrain`，别名 `/ar`、`/arrows`）

- 玩家：`join`、`leave`、`list`、`help`
- 管理员（`arrowrain.admin` / OP）：`pos1`、`pos2`、`setspawn`、`addspawn`、`clearspawns`、`setlobby`、`setground [Y]`、`setpvpround <回合>`、`save`、`start`、`stop`、`reload`、`debug`

## 架构与关键文件

- 运行模式：经 `ArrowRainRooms` + `ArrowRainSession` 按房间隔离（D22），所有事件（含第 N 回合 PvP 放行）统一走框架 `SessionArbiter` / `onGameEvent`（不再依赖原版 MONITOR 优先级）。

| 职责 | 文件 |
| --- | --- |
| 多房路由 / 会话与事件裁决 | `ArrowRainRooms.java`、`ArrowRainSession.java` |
| 回合、掩体、箭雨与胜负 | `ArrowRainManager.java` |
| 场地、出生点与地面高度 | `ArrowRainArena.java` |
| 命令与配置 | `ArrowRainCommand.java`、`src/main/resources/config.yml` |

## 建场与配置要点

- 场地必须露天（箭从 `rain.arrow-height` 默认 20 格高空落下），掩体高度 `covers.height` 建议保持 2 格。
- 配置段：`round.*`、`covers.*`、`rain.*`、`arena.*`（坐标使用 `tpl:arrowrain` 令牌）。
