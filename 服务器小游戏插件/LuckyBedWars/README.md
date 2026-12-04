# LuckyBedWars（幸运起床战争）

参照 `LuckyPillar` 的架构写的独立起床战争小游戏插件：**红蓝两队、每队一张床、床在则死亡 5 秒后队伍出生点重生、床毁则死亡即淘汰**。只保留 LuckyPillar 的“每 2 秒随机掉一件物品”，没有商店、资源点、缩圈、箭雨/苦力怕雨、终局凋零和时间轴。

- 服务端：Paper 26.2（API `26.2.build.126-stable`），Java 21+（实际服务端用 Java 25）
- 依赖插件：`MiniGameLib` 1.1.1、`HubCore` 1.0.0、`GameWorlds` 1.0.0
- 插件名/命令：`LuckyBedWars` / `/luckybedwars`（别名 `/lbw`）
- 玩家数据命名空间：`luckybedwars`（写在 `plugins/MiniGameLib/players.yml`）

> 本插件**不会自己创建世界**。测试图世界 `world_lbw` 必须先由 `GameWorlds` 创建/加载，否则 `/lbw testmap` 会提示世界未加载。

---

## 1. 安装

1. 把 `LuckyBedWars-1.0.0.jar` 放进服务端 `plugins/`。
2. 确认 `plugins/` 里已有 `MiniGameLib.jar`、`HubCore.jar`、`GameWorlds.jar`。
3. 在 `plugins/GameWorlds/config.yml` 的 `worlds:` 下登记测试图世界（没有就新增）：

```yaml
worlds:
  world_lbw:
    enabled: true
    environment: NORMAL
    type: FLAT
    fixed-time: 6000
    difficulty: NORMAL
    pvp: true
    mob-spawning: false
    weather-cycle: false
    fire-spread: false
    mob-griefing: false
```

4. 重启服务端。控制台应出现：

```text
[LuckyBedWars] 已加载 N 个起床战争场地，随机池 ... 件物品
[LuckyBedWars] LuckyBedWars 已启用（幸运起床战争）
```

5. 生成测试图并开一局（控制台/OP 都可以）：

```text
/lbw testmap test
/lbw join test        # 玩家执行
/lbw start test       # OP 执行；不执行则等待 30 秒自动开始
```

`/lbw testmap` 会在 `world_lbw` 的 `(0, 80, 0)` 附近现生成 65×45 的天空竞技场：两队 9×9 基地、各一张床、中央装饰柱，等待室在竞技场北侧（z=-30）；重复执行会先清掉旧测试图再重建。

---

## 2. 玩法

- 开局自动分到红队/蓝队（按人数自动平衡，人数不限，`max-players: 0`）。
- 每 2 秒给所有存活玩家随机掉 1 件物品（武器/工具/装备/方块/食物/生物蛋/其他，床已被排除）。
- 死亡时**背包、护甲、副手、光标里的物品全部掉在死亡点**。
- 自己队的床还活着：死亡后 5 秒在队伍出生点重生（提前点重生会先在出生点旁观，倒计时结束再恢复生存）。
- 自己队的床被拆：该队之后死亡直接淘汰；**拆床瞬间正在等待重生的同队玩家也会立即淘汰**。
- 某队玩家清空 → 另一队获胜；两队都清空 → 平局；结算展示 8 秒后全体回主城。
- 床只能被敌方玩家拆；自己拆自己的床、对局中爆炸/活塞/火烧床都会被拦截。
- 地图方块不可破坏；玩家自己放的方块可以拆，但对局结束会清掉。测试图整张图会在结算后清除，等待室平台保留。
- **手动地图划选区后整块重置**：开局和结算都会把选区还原到 `/lbw save` 时采集的基线，包括被拆的床、玩家放的方块、箱子/陷阱箱等容器里的物品、地上的掉落物和投掷物。选区外的等待室/大厅不受影响；末影箱方块只还原方块本身，内容按玩家单独处理。
- **开局后木箱（CHEST/TRAPPED_CHEST）和末影箱不可挖掘**：爆炸、活塞、火烧也不能破坏；等待阶段仍然可以自由改图。
- **玩家末影箱单局保存**：开局时把每人末影箱内容备份到内存并清空；局内可以正常存取、死亡也保留；结算或中途离场时清空本局内容并还原进局前内容。注意这是内存备份，服务器崩溃/重启会丢当局限定内容。
- **没开局（等待阶段）不锁世界**：和幸运之柱一样，可以自由放/拆方块、用活塞、让火蔓延，方便建场和改图；只有对局进行中（含结算 8 秒）才保护场地。测试图每次开局都会重新生成，所以在测试图里改的东西不会保留。
- 没有商店/村民/资源点，也不限制合成（合成默认被服务端规则限制时以服务端为准）。

---

## 3. 指令与权限

主命令：`/luckybedwars`，别名 `/lbw`。

| 指令 | 权限 | 说明 |
|---|---|---|
| `/lbw help` | `luckybedwars.use` | 帮助 |
| `/lbw join [场地]` | `luckybedwars.use` | 加入等待室；只有一个场地时可省略场地名 |
| `/lbw leave` | `luckybedwars.use` | 离开当前对局/等待室（等待室右键“离开游戏”床也一样） |
| `/lbw list` | `luckybedwars.use` | 场地列表与状态 |
| `/lbw stats [玩家]` | `luckybedwars.use` | 战绩（胜/场/击杀/拆床） |
| `/lbw info [场地]` | `luckybedwars.use` | 场地详情（状态/人数/床/出生点） |
| `/lbw create <场地> [世界]` | `luckybedwars.admin` | 新建空场地，默认世界 `default-world` |
| `/lbw remove <场地>` | `luckybedwars.admin` | 删除场地（对局中会先强制结束） |
| `/lbw setup <场地>` | `luckybedwars.admin` | 进入建场模式（等待室/出生点/床/选区/保存/退出） |
| `/lbw testmap [场地]` | `luckybedwars.admin` | 在 `testmap.world` 生成/重建测试图 |
| `/lbw start [场地]` | `luckybedwars.admin` | 立即开始（3 秒倒计时） |
| `/lbw stop [场地]` | `luckybedwars.admin` | 强制结束并清场 |
| `/lbw setlobby <场地>` | `luckybedwars.admin` | 把等待室设在你脚下（不会改场地世界） |
| `/lbw setspawn <场地> <red\|blue>` | `luckybedwars.admin` | 把队伍出生点设在你脚下 |
| `/lbw setbed <场地> <red\|blue>` | `luckybedwars.admin` | 对准一张床右键/准星 6 格内设置队伍床 |
| `/lbw save` | `luckybedwars.admin` | 保存所有场地，并重新采集已划选区场地的快照基线 |
| `/lbw reload` | `luckybedwars.admin` | 重载配置（会取消所有等待倒计时） |

权限：

```yaml
luckybedwars.use:
  default: true
luckybedwars.admin:
  default: op
```

---

## 4. 手动建场（不用测试图）

1. 在目标世界摆好地图（两队基地、床、等待室），床必须是真实放置的床方块。
2. `/lbw create mymap world_xxx`
3. `/lbw setup mymap`，会传送到场地世界并给 8 个工具：
   - 纸：等待室点（站在位置右键）
   - 红/蓝羊毛：红/蓝队出生点（站好右键）
   - 红/蓝床：对准完整床右键（自动识别床头/床尾）
   - 金铲子：场地选区，左键点第一个角，右键点对角（两点都必须在场地世界）
   - 绿宝石：保存场地并采集选区快照
   - 屏障：退出建场
4. 选区要把两队基地、床、中间战场都包进去；等待室/大厅请放在选区外。选好后右键绿宝石保存。
5. 保存后 `/lbw info mymap` 应显示 `就绪`；`/lbw join mymap` 开一局。
6. 不想用工具时也可以用 `/lbw setlobby`、`/lbw setspawn`、`/lbw setbed` 逐点设置，最后 `/lbw save`（选区仍需在建场模式里用金铲子划）。

注意：

- 等待室/出生点/床都必须和场地世界（`/lbw create` 时指定的那个世界）一致，床的脚/头两格都要是床。`/lbw setlobby`、`/lbw setspawn`、`/lbw setbed` 现在**不会**再改写场地世界；站错世界会直接提示，而不是把整个世界认成场地。
- 手动图划了选区后，快照存在 `plugins/LuckyBedWars/arena-<场地>.snap`。开局和结算都会把选区整块还原到这份基线（方块 + 箱子/陷阱箱等容器物品 + 掉落物）。**改完地图或选区后必须重新 `/lbw save`**，否则旧快照范围对不上会被拒绝开局。
- 没划选区的旧场地仍按旧逻辑：只恢复床、清玩家放置的方块，不做整图快照。建议尽快补划选区并 `/lbw save`。
- 选区体积默认上限 100 万方块（`max-snapshot-blocks`）；普通 65×45×40 场地约 12 万，不用担心。
- 测试图是插件现场生成的，结算会整图清除；等待室平台在竞技盒外，会保留。

---

## 5. 配置（`plugins/LuckyBedWars/config.yml`）

```yaml
min-players: 2          # 至少多少人才能自动开始
max-players: 0          # 0 = 不限人数
respawn-seconds: 5      # 床在时死亡重生秒数（1~30）
loot-interval: 2        # 每多少秒随机掉一件物品（1~30）
loot-bossbar: true      # 顶部 BossBar 显示下次掉落倒计时
pvp: true               # 对局内玩家互伤
friendly-fire: false    # 同队互伤
settle-seconds: 8       # 结算展示秒数（1~30）
max-snapshot-blocks: 1000000  # 手动图选区快照的方块数上限
default-world: world_lbw
testmap:
  world: world_lbw
  x: 0
  y: 80
  z: 0
loot-weight-weapon: 25
loot-weight-tool: 20
loot-weight-armor: 10
loot-weight-block: 25
loot-weight-food: 10
loot-weight-spawn-egg: 5
loot-weight-other: 20
loot-enchant-chance: 0.35
loot-enchant-max-level: 1
loot-banned-items: []
countdown:
  enabled: true
  seconds: 3
  freeze: true
  title: '&e游戏即将开始：{time}'
  subtitle: '&7准备好'
arenas: {}
```

说明：

- 七类权重是相对值，按比例分配；全填 0 会退回默认值。
- `loot-banned-items` 可以写英文材料名，例如 `[TRIDENT, MACE, TNT]`；床无论如何都不会进随机池。
- `arenas` 由插件维护，不要手动改；场地名建议用英文/数字，避免命令补全和 YAML 路径问题。
- 等待室自动开始由 `MiniGameLib.WaitCountdown` 提供：至少 `min-players` 人后倒计时 30 秒；OP 在等待室右键“开始游戏”纸可立即开局（3 秒倒计时）。

---

## 6. 从源码构建

源码目录：`src/main/java/com/luckybedwars/`，资源：`src/main/resources/{plugin.yml,config.yml}`。

依赖 classpath 需要：

- Paper 26.2 API（`io.papermc.paper:paper-api:26.2.build.126-stable` 及其依赖）
- `MiniGameLib`、`HubCore` 的已编译 classes 或 jar
- JDK 21+（`--release 21`）

示例（Windows PowerShell，按自己的路径调整）：

```powershell
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass -Force
. 'D:\BuildBattle\paper-classpath.ps1'   # 或手动拼 paper-api + adventure + guava 等 jar
$cp = (($paperCp + @(
  'D:\BuildBattle\.build\out\MiniGameLib.classes',
  'D:\BuildBattle\.build\out\HubCore.classes'
)) -join ';')

& javac --release 21 -encoding UTF-8 -d build\classes -cp $cp `
  (Get-ChildItem src\main\java -Recurse -Filter *.java | % FullName)

& jar --create --file build\LuckyBedWars-1.0.0.jar `
  -C build\classes . -C src\main\resources .
```

构建产物：`build/LuckyBedWars-1.0.0.jar`（约 66 KB，包含 `plugin.yml`、`config.yml` 和全部 class）。

---

## 7. 已验证 / 已知边界

已在隔离的 Paper 26.2 测试服（端口 25599，`world_lbw` FLAT）验证：

- 插件正常 enable，随机池 1496 件物品，七类权重正确；
- `/lbw testmap test` 可生成测试图并保存 `arenas.test`（验证时中心 (0.5,80,0.5)、红/蓝出生点、红/蓝床 foot/facing 均正确）；
- `/lbw list`、`/lbw info`、`/lbw reload`、`/lbw remove`（控制台）正常，删除后 `arenas: {}` 不会复活旧场地；
- 启动/重载日志无插件异常。

未做真人多人对局测试（需要真实客户端加入）；死亡/拆床/胜负逻辑按上述规则实现，建议上线前用两个客户端完整打一局确认手感与结算。

已知边界：

- 只支持红蓝两队，不支持多队/单人模式。
- 不生成世界；`world_lbw` 必须由 `GameWorlds` 注册。
- 没有商店、资源点、队伍升级、陷阱、时间轴。
- 观战者可以飞行；结算 8 秒后统一送回主城。
- 测试图整图由插件生成/清除；手动图划了选区后按 `arena-<场地>.snap` 快照整块重置，未划选区时仍只恢复床并清玩家放置方块。
- 快照/末影箱备份都在内存或本地文件里：服务器崩溃时，正在进行的对局的末影箱备份会丢，但已保存的 `.snap` 文件不受影响。
