# MemoryFlip（记忆翻牌）

> 房间化派对子游戏（`v1.16.1`，key `memoryflip`，接入 `GameSession` + `RoomManager`，0 `@EventHandler`）。

## 玩法规则

- 每名玩家分到一面竖直翻牌墙（默认 `4×4 = 16` 格，乘积须为偶数），墙上挂满问号地图画的物品展示框；物品池按对随机分配，每局重新播种。
- 左键或右键点击两张不同的展示框翻牌，延迟 `review-delay-ticks`（默认 20 tick）核对：相同则变为 ✓ 并 `+1` 分，不同则翻回问号。
- 局内将玩家的 `entity_interaction_range` 放宽至 `board.touch-distance`（默认 8 格）并隐藏头顶名字防遮挡；全员完成或超时按用时 / 配对数排前三，记入 `players.yml`（`games.memoryflip`）并上报 `ArcadeBridge`。

## 命令（`/memory`，别名 `/mem`、`/memoryflip`、`/flip`）

- 玩家：`join`、`leave`、`list`、`stats [玩家]`、`help`
- 管理员（`memory.admin` / OP）：`build [人数]`（偶数 4–32，生成四排严格对称翻牌墙、地台与展示框）、`setlobby`、`save`、`start`、`stop`、`reload`、`stats reset`

## 架构与关键文件

- 运行模式：经 `MemoryFlipSession` 按房间隔离（D22），0 `@EventHandler`；墙面、地台与展示框均受区域保护，开局先强制加载区块并去重重复展示框。

| 职责 | 文件 |
| --- | --- |
| 框架会话与展示框交互/保护事件 | `MemoryFlipSession.java` |
| 对局流程、配对核对、排名与结算 | `MemoryFlipManager.java`、`MemoryGame.java` |
| 四排对称建场、展示框与地图画渲染 | `MemoryFlipArena.java`、`MapArt.java`、`PlayState.java` |
| 命令与配置 | `MemoryFlipCommand.java`、`src/main/resources/config.yml` |

## 配置要点（`plugins/MemoryFlip/config.yml`）

- `min-players`、`max-players`、`game-seconds`（交付服 90 秒）、`countdown-seconds`、`review-delay-ticks`
- `board.{rows,cols,spacing,touch-distance,wall-material,floor-material,items}`、`lobby`（`tpl:mini_games`）
- 2027-01-01 交付服已将翻牌加入街机随机池。派对和单开都要在 `maps.yml` 的 `mini_games` 模板内登记同名的 `memoryflip` 区域。单开地图的 `entry` 用作翻牌等待点。
- 模板上现有 20 面墙，按 `boards` 的站位、展示框和保护方块复用。同房最多 16 人，每面墙 16 张牌。无配置墙时才在场地内自动生成，整组墙和地台超界时停止铺设。房间销毁时丢弃临时布局。
- 在建图世界执行 `build`、`setlobby` 和 `save`。临时房间拒绝这三个编辑命令。`tools/smoke-mainline.sh` 可在隔离服验证双房翻牌及转入派对。
