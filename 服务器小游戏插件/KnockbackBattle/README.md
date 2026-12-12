# KnockbackBattle（击退大战）

> 房间化派对子游戏（`v1.10.1`，key `knockback`，接入 `GameSession` + `RoomManager`，0 `@EventHandler`）。

## 入口和随机池

交付服沿用 2026-12-05 服包的 `ArcadeParty/config.yml`，其中 `games.knockback.enabled` 为 `false`。玩家仍可在街机菜单单独选击退大战。管理员可用 `/hub create knockback knockback_mini_game room_kb` 开测试房。只有在派对设置中重新勾选后，随机组局才会抽到它。仓库内随插件提供的初始配置与这份服包的开关不同。

本游戏默认使用 26.2 原生战斗规则。击退镐、风弹和免伤都由本局裁决。高台之王使用的咸鱼属于另一个游戏。

## 玩法规则

- 交付服有 10 个出生点，最多 16 人参战。每局先去重打乱，前 10 人各占一个点，从第 11 人起按顺序复用。超过 16 人由派对安排旁观。上游的 `64e01ce8` 已采用这种分配方式。
- 自由混战击退游戏：开局获得速度与跳跃提升效果、一把击退镐（默认铁镐，左键击退）和风弹（右键发射并附带自身反冲，按周期补充弹药）。
- 局内取消所有血量伤害，仅保留速度击退；将对手打落至 `arena.void-y` 以下即淘汰转旁观。
- 仅剩 1 人立即获胜，`game-seconds`（默认 180s）到点时所有存活者共同获胜，并上报 `ArcadeBridge`。

## 命令（`/knockback`，别名 `/kb`）

- 玩家：`join`、`leave`、`list`、`help`
- 管理员（`kb.admin` / OP）：`setpos1`、`setpos2`、`setlobby`、`addspawn`、`clearspawns`、`setvoid [Y]`、`save`、`start`、`stop`、`reload`

## 架构与关键文件

- 运行模式：经 `KnockbackRooms` + `KnockbackSession` 按房间隔离（D22），0 `@EventHandler`；风弹道具有 PDC 标记，发射后是外显为 `WIND_CHARGE` 的无重力 `Snowball`。发射时对局记录投射物 UUID，即使投掷者换房也由原局处理命中。

| 职责 | 文件 |
| --- | --- |
| 多房路由 / 会话与击退/投射物事件 | `KnockbackRooms.java`、`KnockbackSession.java` |
| 击退、弹药补充、淘汰与结算 | `KnockbackManager.java` |
| 场地边界、出生点与虚空高度 | `KnockbackArena.java` |
| 命令与配置 | `KnockbackCommand.java`、`src/main/resources/config.yml` |

## 配置要点（`plugins/KnockbackBattle/config.yml`）

- `min-players`、`max-players`、`game-seconds`、`player-effects.{speed,jump-boost}`
- `stick.{material,name,knockback,cooldown-seconds}`、`wind-charge.{speed,use-cooldown-seconds,ammo,knockback}`、`arena.*`（`tpl:mini_games`）

## 回归

使用[工具说明](../../tools/README.md)中的离线回环隔离副本，临时移开 SkinsRestorer，执行 `tools/smoke-knockback.sh <副本目录>`。脚本只用正式插件，保持交付服的随机池配置。四名假玩家会开两间房，测试铁镐、风弹、咸鱼、换房、虚空淘汰和回收。它会产生测试对局与战绩，请使用可丢弃的副本。

| 检查项 | 交付配置预期 |
| --- | --- |
| 击退镐命中 | 水平 1.20，竖直 0.45，冷却 8 tick |
| 风弹连点 | 一次有效发射，冷却 10 tick。投掷者换房后仍能击退原房目标 |
| 高台之王咸鱼 | 水平 1.20，竖直 0.50，冷却 6 tick |
| 受击者血量 | 服务器实体值和客户端收到的血量均保持 20 |
