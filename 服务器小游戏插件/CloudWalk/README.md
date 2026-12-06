# CloudWalk（云中漫步）

> D26 主城常驻无尽跑酷设施（`v1.0.1`，key `cloudwalk`，`contract: 1`，接入 `GameSession` + 动态跑道 `RegionRegistry`，0 `@EventHandler`）。

## 玩法规则

- 主城高空随时可玩的无尽跑酷：`/cloudwalk` 打开难度菜单（简单 / 中等 / 困难，各难度独立排行与头衔），脚下生成起始方块、前方预生成 3 块真实方块（下一块套发光 `BlockDisplay` 标记），玩家以方形螺旋铺开至互不重叠的独立通道。
- **计分**：普通跳 `+1`，直行「三远一高（水平 4 + 上升 1）」与「四格跳（水平 5）」`+2`；掉出当前块 `Y-3` / 越出通道 / 传送 / 下线 / 死亡 / 飞行滑翔 / 珍珠烟花 / 切创造旁观 / `/hub` 时结束并清空本局方块、还原原背包（无挂机超时）。
- **自定义道具**：局内第 1 格「选择跑酷方块」（烈焰棒打开 54 格方块池开关菜单，存 `players.yml`），第 2 格「音效开关」（音符盒）。
- **头衔联动（`PlayerTitles`）**：各难度前十自动授予/收回对应头衔（高难度前十同时获得低难度头衔）；另有隐藏头衔「利立浦特的踏云者」（`cw_lilliput`）——在 `LobbyToys` 缩小药水状态下任意难度单局跳满 10 格触发（`LobbyToys` 特意允许云中漫步期间继续使用小玩具，属设计要求）。
- **全息排行榜**：支持 `/cloudwalk top place` 放置固定朝向 `TextDisplay` 榜，点击底部 `Interaction` 区域「下一页 >>>」按玩家私有翻页切换难度。

## 命令（`/cloudwalk`，别名 `/parkour`、`/云中漫步`）

- 玩家：`/cloudwalk` / `join`（难度菜单）、`easy|medium|hard`、`leave`、`top [难度]`、`stats [玩家]`、`help`
- 管理员（`cloudwalk.admin` / OP）：`pos1`、`pos2`、`setstart`、`setlobby`、`info`、`reload`、`reset <玩家|all>`、`top place|remove`、`debug`

## 架构与关键文件

- **D26 常驻形态**：通过 `CloudWalkVenueSession` 接入框架会话与事件分发（0 `@EventHandler`），每名玩家开跑时按分配到的通道盒动态向 `RegionRegistry` 登记区域、结束时释放；难度与方块池菜单实现 `GameMenu`；数据统一写入 `plugins/MiniGameLib/players.yml`（命名空间 `cloudwalk`）。

| 职责 | 文件 |
| --- | --- |
| 框架会话与事件派发 | `CloudWalkVenueSession.java` |
| 跑酷主循环、通道分配、全息榜与头衔同步 | `CloudWalkManager.java`、`ParkourSession.java` |
| 路径生成与通道盒模型 | `PathGenerator.java`、`LaneBox.java`、`BlockPos.java`、`Direction.java` |
| 难度与方块池菜单（`GameMenu`） | `DifficultyMenu.java`、`PaletteMenu.java` |
| 命令、配置与元数据 | `CloudWalkCommand.java`、`CloudWalkSettings.java`、`src/main/resources/{config,plugin}.yml` |

## 配置要点（`plugins/CloudWalk/config.yml`）

- `region` / `start` / `lobby`（专用纯空气高空区域，支持 `start.random` / `start.random-y`）
- `lane.{gap,height-step,max}`、`path.{distances,heights,queue-length,turn-chance,special-first-blocks,blocks}`
- `difficulties.{easy,medium,hard}`、`leaderboard.default-difficulty`
- 统一随主构建脚本 `tools/build.sh --deploy` 编译，勿将本机测试 `config.yml` 覆盖线上区域。
