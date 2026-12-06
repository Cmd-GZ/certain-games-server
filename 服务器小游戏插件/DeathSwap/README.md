# DeathSwap（死亡交换）

> 房间化独立 & 派对子游戏（`v0.2.0`，key `deathswap`，接入 `GameSession` + `RoomManager`，0 `@EventHandler`）。

## 玩法规则

- 生存模式定时环状交换位置的 PvP 小游戏：每人（单人）或每队（2–4 队）分配一座程序化生成的浮空岛（10 种群系主题，含矿脉、洞穴、刷怪笼与地表木材，无岩浆湖仅单格岩浆）。
- 开局发石质五件套工具（槽位 0–4）与 64 个牛排（槽位 8）；默认每 30 秒全员环状置换位置（背包随人走，无固定点，同队不互换），交换前 5/3/2/1 秒倒计时提醒。
- 开局固定白天，第 5 次交换后客户端天空切为夜晚并开启定时定制刷怪（自然刷怪始终关闭）；岛周有隐形屏障墙，跌落虚空无伤回传当前所属岛出生点。
- 致命伤害取消并原地切换旁观（不进死亡界面、不掉落），队友免 PvP；支持断线重连恢复背包与席位（超时 120s 淘汰）。最后存活的个人/队伍获胜，写入 `players.yml`（`games.deathswap`）并上报 `ArcadeBridge`。

## 命令（`/deathswap`，别名 `/ds`）

- 玩家：`menu`（开房/加房界面）、`create solo`、`create team <2-4>`、`join <房间>`、`start`、`leave`、`list`、`stats [玩家]`
- 管理员（`deathswap.admin` / OP）：`admin reload|stop <房间>`
- 派对专用：`party join`、`party start`

## 架构与关键文件

- 运行模式：从虚空模板 `tmpl_ds` 实例化房间世界（`maps.yml` 登记「单人 / 团队2队 / 团队3队 / 团队4队」四张入口，并已纳入派对 6 模板地图），经 `DeathSwapSession` 接入框架会话与事件分发（0 `@EventHandler`），收场自动销毁房间世界。

| 职责 | 文件 |
| --- | --- |
| 会话与框架事件接入 | `DeathSwapSession.java`、`listener/GameListener.java`（辅助逻辑，无 `@EventHandler`） |
| 房间状态机、交换与刷怪 | `game/Room.java`、`game/RoomManager.java` |
| 程序化浮空岛与群系主题 | `map/IslandGenerator.java`、`map/IslandTheme.java`、`map/StagedEditor.java` |
| GUI / 命令 / 战绩 | `menu/*`、`command/DeathSwapCommand.java`、`stats/Stats.java` |

## 配置要点（`plugins/DeathSwap/config.yml`）

- `room.*`（人数、最大房间、开局倒计时、断线宽限）
- `swap.{interval-seconds,warnings}`
- `map.{island-radius,ring-radius,surface-y,depth,barrier-top-y,void-y,max-build-y,start-time,night-at-swaps,night-time,mob-spawner-count,blocks-per-tick}`
- `mobs.{enabled,start-after-swaps,interval-seconds,min-per-island,max-per-island,max-per-island-alive}`
