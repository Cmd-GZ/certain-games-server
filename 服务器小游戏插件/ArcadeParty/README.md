# ArcadeParty（街机派对）

> 多世界派对编排与单局子游戏套壳引擎（`v1.23.1`，key `arcadeparty`，接入 `GameSession` + `RoomManager`）。

## 玩法与编排模式（D17）

将多个迷你小游戏以不重复顺序串烧成一场派对：每局前三名获得 3 / 2 / 1 颗星，局间在等待区展示累积星星榜，全部打完后在观众席与领奖台按第三 → 第二 → 第一依次现身放烟花。

支持两种编排属性 `flow`（可由 `maps.yml` 的 `policy:` 按房间覆盖）：
- **`flow: party`**：完整多局派对，从启用的小游戏池中随机抽取 `games-per-party` 关，打完走领奖台。
- **`flow: single`（`PARTY_OF_ONE`）**：当玩家从「迷你小游戏」子菜单或 `/hub create arcadeparty:<子游戏>` 单开派对子游戏时自动启用，只跑指定的 1 关，跳过领奖台并直接收场销毁房间。

## 派对子游戏池（交付服共 20 个）

通过 `com.hub.api.ArcadeBridge.report(key, firsts, seconds, thirds)` 回报前三名。交付服 `ArcadeParty/config.yml` 登记如下：
- **参与随机抽取（15 个）**：`digtobottom`、`anvilbattle`、`animalslaughter`、`snakeparty`、`hotpotato`、`tntrun`、`grouprace`、`jumpfill`、`hillking`、`oneshot`、`arrowrain`、`bombard`、`redlight`、`seatgrab`、`deathswap`
- **只允许单独选图（5 个）**：`colorparty`、`knockback`、`landclaim`、`memoryflip`、`firejumper`

指定单局时，框架通过 `single-game` 传入游戏键，仍检查命令与可用场地。`/arcade menu` 中的开关控制派对随机抽取。

> 完整派对房间在 `maps.yml` 中引用 6 个模板（`mini_games`、`hp`、`arrowrain`、`colorparty`、`tr`、`ds`），实际抽取池为「房间地图声明区域提供的子游戏」与「`config.yml` 中 `enabled: true`」的交集。

## 命令（`/arcade`，别名 `/party`、`/arcadeparty`）

- 玩家：`join`、`leave`、`list`、`stars [玩家]`
- 管理员（`arcade.admin` / OP）：`menu`（分页设置菜单，每页 36 格）、`flow <party|single> [小游戏key|-]`、`start`、`stop`、`setlobby`、`setaudience`、`setpodium <first|second|third>`、`addfirework`、`clearfireworks`、`fireworks`、`save`、`reload`

## 架构与关键文件

- 派对通过 `GameDelegation` 将房间内对应世界与场地委派给每轮子游戏，并在本轮结束后精确撤销委派；切换关卡前统一 `normalizePlayer` 重置模式/隐身/飞行状态并抑制子游戏独立倒计时。
- `ArcadePartyListener` 目前保留 11 个 `@EventHandler`，作为已登记的 I3 父级编排例外（待 D17 二期 `PARTY_MULTI` 收口）。

| 职责 | 文件 |
| --- | --- |
| 派对房间、委派、过渡、颁奖与结算 | `ArcadePartyManager.java`、`ArcadePartySession.java` |
| 管理员设置 GUI | `ArcadePartyMenu.java` |
| 大厅/过渡监听（I3 登记例外） | `ArcadePartyListener.java` |
| 命令与配置 | `ArcadePartyCommand.java`、`src/main/resources/config.yml` |

## 配置要点（`plugins/ArcadeParty/config.yml`）

- `flow` / `flow-game` / `min-players` / `max-players` / `games-per-party` / `transition-seconds` / `round-end-delay-seconds` / `round-timeout-seconds`
- `transition.freeze`、`podium.end-delay-seconds`、`fireworks.*`、`stars.*`、`scoreboard.*`、`games.<key>.*`
- `lobby` 与 `podium.*` 使用 `tpl:mini_games,...` 令牌坐标。
