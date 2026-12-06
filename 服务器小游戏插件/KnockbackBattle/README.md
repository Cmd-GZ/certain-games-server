# KnockbackBattle（击退大战）

> 房间化派对子游戏（`v1.10.0`，key `knockback`，接入 `GameSession` + `RoomManager`，0 `@EventHandler`）。

## 玩法规则

- 自由混战击退游戏：开局获得速度与跳跃提升效果、一把击退镐（默认铁镐，左键击退）和风弹（右键发射并附带自身反冲，按周期补充弹药）。
- 局内取消所有血量伤害，仅保留速度击退；将对手打落至 `arena.void-y` 以下即淘汰转旁观。
- 仅剩 1 人立即获胜，`game-seconds`（默认 180s）到点时所有存活者共同获胜，并上报 `ArcadeBridge`。

## 命令（`/knockback`，别名 `/kb`）

- 玩家：`join`、`leave`、`list`、`help`
- 管理员（`kb.admin` / OP）：`setpos1`、`setpos2`、`setlobby`、`addspawn`、`clearspawns`、`setvoid [Y]`、`save`、`start`、`stop`、`reload`

## 架构与关键文件

- 运行模式：经 `KnockbackRooms` + `KnockbackSession` 按房间隔离（D22），0 `@EventHandler`；风弹使用无重力自定义 `Snowball`（外显 `WIND_CHARGE` + PDC 标记）确保弹道与击退稳定。

| 职责 | 文件 |
| --- | --- |
| 多房路由 / 会话与击退/投射物事件 | `KnockbackRooms.java`、`KnockbackSession.java` |
| 击退、弹药补充、淘汰与结算 | `KnockbackManager.java` |
| 场地边界、出生点与虚空高度 | `KnockbackArena.java` |
| 命令与配置 | `KnockbackCommand.java`、`src/main/resources/config.yml` |

## 配置要点（`plugins/KnockbackBattle/config.yml`）

- `min-players`、`max-players`、`game-seconds`、`player-effects.{speed,jump-boost}`
- `stick.{material,name,knockback,cooldown-seconds}`、`wind-charge.{speed,use-cooldown-seconds,ammo,knockback}`、`arena.*`（`tpl:mini_games`）
