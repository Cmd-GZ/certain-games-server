# DeathSwap（死亡交换）

> 速查卡（AI 先读这里，别先读源码）

- **一句话职责**：生存模式定时随机交换位置的 PvP 小游戏。每人/每队一座程序化浮空岛，
  每 `swap.interval-seconds`（默认 30 秒）全员按环状置换交换位置，死亡即淘汰，活到最后获胜。
- **入口**：`com.deathswap.DeathSwapPlugin#onEnable`
- **主城入口**：HubCore 中央菜单（右键指南针）第 28 格「死亡交换」，点击执行 `/ds menu`；
  `plugin.yml` 带 `minigame` 标记，会登记到 tab 分区与加入播报。
- **命令**：`/deathswap`（别名 `/ds`）
  - `/ds menu` 房间菜单（开房/加入）
  - `/ds create solo` / `/ds create team <2-4>`
  - `/ds join <房间号>`、`/ds start`（房主/管理员）、`/ds leave`、`/ds list`、`/ds stats [玩家]`
  - `/ds admin reload|stop <房间号>`（`deathswap.admin`）
  - `/ds party join|start`（街机派对专用：自动创建/加入同一间房、控制台开局）
- **权限**：`deathswap.use`（默认 true）、`deathswap.admin`（默认 op）
- **数据目录**：`plugins/DeathSwap/`（`config.yml`、`regions.yml` 区域计数器、旧 `data.yml` 迁移用）
- **玩家记录**：命名空间 `deathswap`，键 `games/wins/kills.<uuid>` + `names.<uuid>`，写进 `MiniGameLib/players.yml`
- **游戏世界**：`world_ds`，由 GameWorlds 托管（`type: VOID`、困难、PVP、刷怪、自然昼夜、随机天气）；
  岛屿全部由本插件按房间生成。**必须先在 GameWorlds 配置里加 `world_ds` 并重启一次**。

## 规则（已与用户确认）

1. 生存模式、死亡不掉落；最终存活的一人/一队获胜，结束后回主城、房间关闭。
2. 加入房间后在**等待区平台**（`world_ds` 区域中心高处）等待开局，开局倒计时结束后才传送到各自浮空岛。
2. 每 30 秒（可调）全员交换位置，交换前 5/3/2/1 秒提示。
   - 单人：随机环状置换，a→b→c→a，**没有固定点、没有人不交换**。
   - 团队：每队一座岛，整队换到下一队的岛；队员按顺序一一接管对方队员的**精确坐标与视角**；
     人数不等时，多出的队员落到目标岛出生点。同队队员之间永远不互换。
3. 交换时**背包跟着人走**，不交换物品。
4. 血量归零时**不进入死亡界面**：取消致命伤害、回满血并直接切换成旁观者（背包保留）；
   队友之间免 PvP 伤害，岩浆/爆炸/摔落/陷阱等环境伤害照常。
5. 每座岛外围一圈**隐形屏障墙**（从岛底到 `barrier-top-y`），岛与岛之间完全隔开但互相可见；
   屏障不可破坏。掉进虚空不受伤害，直接传回**当前所属岛出生点**。
6. 每个房间在专用世界里占用一块独立远端区域（`regions.yml` 递增编号），互不干扰。
7. 开局后不接新人；掉线保留席位，重连回本局（并还原对局背包）；单人掉线超过
   `room.offline-eliminate-seconds`（默认 120 秒）按淘汰处理；全员掉线超过 `room.empty-grace-seconds` 关房。
8. 开局固定白天（`map.start-time`，默认 1000）；第 `map.night-at-swaps`（默认 5）次交换后
   天空切换为夜晚（`map.night-time`，默认 18000）。时间用客户端时间实现，多房间互不影响。

## 地图生成

每座岛随机分配一个群系主题，主题决定地表、植被、危险方块与该环境的怪物：

| 主题 | 群系 | 危险/怪物 | 额外资源 |
| --- | --- | --- | --- |
| 地狱荒原 | NETHER_WASTES | 岩浆块、灵魂火、单格岩浆；猪人（免疫僵尸化）、疣猪兽、猪灵蛮兵 | 石英、下界金矿、远古残骸 |
| 雪原 | SNOWY_PLAINS | 细雪（冰冻）、甜浆果丛；流浪者（冰骷髅）、北极熊 | 绿宝石 |
| 沙漠 | DESERT | 仙人掌；尸壳 | 金矿 |
| 雨林 | JUNGLE | 女巫、蜘蛛、史莱姆；熊猫/鹦鹉（和平） | 常规矿脉 |
| 森林 | FOREST | 僵尸、骷髅、蜘蛛、苦力怕、甜浆果丛 | 常规矿脉，树非常多 |
| 露天钟乳洞穴 | DRIPSTONE_CAVES | 滴水石锥（摔落/穿刺）、单格岩浆；僵尸/骷髅/洞穴蜘蛛 | 铁、铜、紫水晶洞 |
| 蘑菇岛 | MUSHROOM_FIELDS | 单格岩浆；僵尸/骷髅/女巫；哞菇 | 常规矿脉 |
| 樱花繁茂洞 | CHERRY_GROVE | 大型垂滴叶、滴水石锥、单格岩浆；沼骸（Bogged） | 绿宝石、紫水晶洞 |
| 恶地 | BADLANDS | 仙人掌、单格岩浆；尸壳/骷髅 | 大量金矿 |
| 末地荒岛 | END_BARRENS | 末影人、单格岩浆 | 常规矿脉 |

所有岛地下都有煤/铁/铜/金/红石/青金石/钻石/绿宝石矿脉、洞穴、洞穴内零散的单格岩浆，
以及若干**刷怪笼**（每岛 `map.mob-spawner-count` 个，类型按主题）。
地表不生成岩浆，也不会生成岩浆湖，只有用石头/岩浆块围起来的单格岩浆。
每座岛地表都会保证有木头：普通主题有树/倒木，沙漠和恶地会生成横躺的枯木，森林主题树非常多。
- 岛屿半径按岛上人数扩大：`map.island-radius + (人数-1) * map.island-radius-per-member`，上限 `map.island-radius-max`。
- 木头数量在 `wood.min`~`wood.max` 里随机，再按岛上人数（`per-member`）和全局人数（`per-player`）加成；
  森林主题额外乘 `wood.forest-multiplier`。
- 出生点会在方块生成完后自动选一个头顶开阔、不在坑洞/洞穴里的位置，并清出站脚空间。
- 对局开始时每人物品栏最后一格（快捷栏槽位 8）会获得一组牛排（64 个），
  同时获得一套石质工具：石剑、石镐、石斧、石锹、石锄（槽位 0–4）。

## 定制刷怪

每 `mobs.interval-seconds`（默认 30 秒）每座岛刷 `min/max-per-island` 只本主题敌对怪，
全部随机头盔（防日晒）+ 随机护甲/武器，装备强度随对局时间（每 3 分钟一档）提升；
每岛同时存活怪物上限 `mobs.max-per-island-alive`。
**自然刷怪已关闭**（GameWorlds `world_ds.mob-spawning: false`，插件也会设置 `doMobSpawning=false`），
只有第 5 次交换后的**定制刷怪**和岛下的**刷怪笼**会出怪；
`mobs.enabled: false` 可完全关闭定制刷怪，`map.mob-spawner-count: 0` 可移除刷怪笼。
**自定义刷怪默认在第 5 次交换之后才开始**（`mobs.start-after-swaps`，设 0 = 开局就刷）。

## 关键文件

| 文件 | 职责 |
| --- | --- |
| `game/Room.java` | 房间状态机：等待/生成/倒计时/交换/刷怪/死亡/结算/还原 |
| `game/RoomManager.java` | 房间登记、区域编号持久化、掉线重连 |
| `map/IslandGenerator.java` | 程序化浮空岛：群系主题、矿脉、洞穴、岩浆、滴水石、刷怪笼、屏障 |
| `map/StagedEditor.java` | 分帧方块写入，避免生成岛屿时卡服 |
| `map/IslandTheme.java` | 群系主题与随主题刷新的怪物 |
| `listener/GameListener.java` | 死亡/重生、虚空回传、队友免伤、屏障保护、猪人免疫 |
| `menu/*` | 房间列表/创建/选队菜单 |
| `command/DeathSwapCommand.java` | `/ds` 命令 |
| `stats/Stats.java` | 战绩读写 |

## 配置要点（`plugins/DeathSwap/config.yml`）

- `world`：游戏世界名（默认 `world_ds`）
- `room.min-players` / `max-players` / `max-rooms` / `region-spacing` / `start-countdown-seconds`
- `swap.interval-seconds`（默认 30）、`swap.warnings`（默认 `[5,3,2,1]`）
- `map.island-radius`（20）、`ring-radius`（160）、`surface-y`（96）、`depth`（48）、`barrier-top-y`（320）、`void-y`（20）、`max-build-y`（176，最高建筑高度）
- `map.start-time`（1000，开局白天）、`map.night-at-swaps`（5，第几次交换后入夜）、`map.night-time`（18000）
- `mobs.enabled`（true，定制刷怪开关）、`mobs.start-after-swaps`（5）
- `map.mob-spawner-count`、`map.blocks-per-tick`（生成速度，默认 12000）
- `mobs.interval-seconds`、`mobs.min/max-per-island`、`mobs.max-per-island-alive`

## 常见坑

- **必须先在 GameWorlds 里加 `world_ds` 并重启一次**，否则开房会提示找不到游戏世界。
  线上配置在 `server/plugins/GameWorlds/config.yml`，模板在 `GameWorlds/src/main/resources/config.yml`。
- 每个房间都在世界里新开一块远端区域（`regions.yml` 递增），不会覆盖旧地图；长期运行后
  `world_ds` 会慢慢变大，维护时可在无房间时删掉 `world_ds` 世界文件夹让 GameWorlds 重建。
- 屏障方块不可破坏；但玩家仍可能用烟花/珍珠等越过？珍珠撞屏障会停住，屏障一直顶到 320 格。
- 掉虚空回传依赖 `map.void-y`，必须明显低于岛底、又高于虚空伤害高度（默认 20 安全）。
- 交换目标只接受 `world_ds` 内的坐标：有人回大厅/在重连窗口/在别的世界时，不会把主城坐标
  当成交换目标；这类玩家在交换前按“离场”处理（标记淘汰并播报）。
- 等待室规则沿用 MiniGameLib `WaitCountdown`：满人或全员准备 → 3 秒开局；队列里有 OP 时只等 OP 手动开。
- **已接入街机派对**：ArcadeParty 配置里的 `deathswap` 用 `join-command: ds party join`、
  `start-command: ds party start`。派对接管期间不发准备/开始/选队/退出道具，由派对统一切换；
  对局结束会按淘汰顺序把前三名通过 `ArcadeBridge.report("deathswap", …)` 上报星星。
  派对超时切到下一局时，本房间会安静释放，不会把玩家从下一局抢回来。

## 验证方法

1. 重启服务器，确认 GameWorlds 启动日志里有 `world_ds`。
2. `/ds create solo` → 另一名玩家 `/ds menu` 加入 → 全员准备或房主 `/ds start`。
3. 观察到「正在生成地图」→ 3 秒倒计时 → 各自岛上出生；侧边栏显示下次交换秒数。
4. 30 秒后全员交换（提示「交换！」），位置/视角与目标玩家一致；背包不变。
5. 死亡 → 变旁观者、不掉落；最后一人存活时结算并回主城。
6. `/ds stats` 查看对局/胜场/击杀。
