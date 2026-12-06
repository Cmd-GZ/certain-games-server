# BlockedCombat（惊天矿工团）

> 速查卡（AI 先读这里，别先读源码）

- **一句话职责**：OP 框一个长方体区域，每局开始用随机方块把它填满；玩家出生在区域内部的 3×3×2 小口袋里，挖矿、找矿石/工作台/铁砧/木桶（木桶里有下界升级模板等），自由发育后混战。默认 **4 队对抗**，也可切 **单人混战**；每人有可配置生命数，用完转旁观；最后还有存活玩家的队伍/玩家获胜，时间到按剩余生命与击杀排名。主命令 `/blockedcombat`（别名 `/bc`、`/kbg`），显示名 `惊天矿工团`（`v1.1.0`，`contract: 1`，0 `@EventHandler`）。
- **玩法来源**：籽岷 2016《惊天矿工团》+ Gitee PartyGames 的 `src/Blocked` 模块（Bedrock 脚本版）。网上没有现成的 Paper 插件，本品按那套规则用 MiniGameLib/HubCore 重写。
- **入口 / 主流程**：`BlockedCombatPlugin#onEnable` → `BlockedCombatManager#load`（读 `arenas` 与 `PlayerStats` 命名空间 `blockedcombat`）→ 等待室 `WaitCountdown` → `#start`（校验人数/出生点 → `StartCountdown` → 分队/分出生点 → 把玩家放等待点）→ `#beginFill`（分批随机填充 + 出生点附近安全方块 + 木桶战利品）→ `#beginLive`（传送进出生口袋、生存模式、60 级、清背包、开计时）→ 死亡 `#handleDeath`（扣命、击杀统计、复活/旁观）→ `#checkElimination` → `#endGame`（排名、写战绩、回大厅、恢复世界规则）。
- **场地怎么建（OP）**：
  1. `/bc create <场名>`（自动进入编辑）；
  2. 站到长方体两个对角，分别 `/bc pos1`、`/bc pos2`（同一个世界，体积上限 `max-volume`）；
  3. 站到想要的深度，`/bc spawn auto 4` 自动在区域内生成一圈出生点；也可以每个位置 `/bc spawn add`。**队伍模式需要 ≥ 队伍数 个出生点，FFA 需要 ≥ 人数 个**（每局人数少时队伍数会自动减少）；
  4. ` /bc lobby ` 设等待点（**必须在区域外**，不然开局会被方块埋住）；可选 `/bc spectator` 设观战落点（默认区域上方 8 格）；
  5. `/bc mode team|ffa`、`/bc teams 2-4`（默认 4，人数少时自动减少）；
  6. `/bc build` 生成一张随机预览图（会清空并覆盖区域内所有方块，站里面会被拒绝）；满意后 `/bc save`。
  7. 把战斗和等待世界登记到 `plugins/MiniGameLib/templates.yml`，在 `maps.yml` 登记地图、入口及战斗区域。战斗区域的 `name` 对应 `arenas` 下的场地名。模板登记后重启服务端，通过 `/hub create blockedcombat <地图>` 建房。
- **命令**：`/bc`（别名 `kbg`）—— 玩家：`join <地图或房间>`、`leave`、`list`、`stats [玩家]`、`help`；管理（`isOp()` 或权限 `bc.admin`）：`create`、`edit`、`remove`、`rename`、`pos1`、`pos2`、`spawn add|auto <数量>|clear|list`、`lobby`、`spectator`、`mode`、`teams`、`build`、`save`、`start [房间]`、`stop [房间]`、`reload`、`stats reset`。
- **配置**：`server/plugins/BlockedCombat/config.yml`（源码模板 `BlockedCombat/src/main/resources/config.yml`）——
  `min-players`（默认 2）、`max-players`（默认 8）、`lives`（默认 3）、`game-seconds`（默认 600，0 = 无时限）、`respawn-protection-seconds`、`fill-blocks-per-tick`、`max-volume`、`max-barrels`、`safe-radius`、`region-margin`、`blocks`（Material: 权重）、`safe-blocks`、`barrel-loot`、`countdown.*`。
  - 建场命令只写正在编辑的场地。房间的队列、世界和对局状态在该局结束时释放，关服时只做收场。
  - 坐标支持 `tpl:<模板键>,x,y,z,yaw,pitch`，也支持以模板目录名开头的同格式坐标。等待点、观战点可各用房间里登记的其他世界。两个角和出生点必须在战斗世界。旧 Bukkit 序列化坐标若引用即将改成离线模板的世界，先在原世界仍加载时保存为上述字符串，再改为模板令牌。
  - 改 `blocks` 权重后不用重建场地，下一局生效；改区域/出生点后要重新 `/bc build`。
- **每局规则**：
  - 地图每局重新随机填满；出生点周围 `safe-radius` 格内只会出现木头/石头/煤等能徒手挖开的方块，避免开局被黑曜石围死。
  - 玩家开局空手、生存模式、**60 级**（方便用场内的附魔台），背包清空；等待室是冒险模式。
  - 木桶按 `barrel-loot` 装战利品，每局最多 `max-barrels` 个；TNT 权重 0.3，可以挖出来点着。
  - **队伍模式友伤关闭**（同队近战/弹射物都取消）；对局中 PvP、摔落伤害开启；等待室不掉血不掉饥饿。
  - 死亡扣 1 命，原版掉落留在原地可被捡走；还有命则在队伍出生点复活（带 `respawn-protection-seconds` 抗性），没命转旁观并传送到观战点。
  - 玩家离开区域（水平 `region-margin` 格、垂直严格不超出区域）直接判死；挖穿顶部走到区域上方也算越界。
  - 队伍全员没命 → 广播「全员淘汰」；只剩 1 个活着的队伍/玩家 → 立即结算。
  - 时间到按「剩余生命 → 存活人数 → 击杀数」排名；同分并列（可能平局）。
- **常改文件**：

  | 需求 | 文件 |
  | --- | --- |
  | 开局/填图/分队/计时/死亡复活/结算/战绩 | `BlockedCombat/src/main/java/com/blockedcombat/BlockedCombatManager.java` |
  | 场地字段（区域/等待点/观战点/出生点/模式/队伍数） | `BlockedCombat/src/main/java/com/blockedcombat/BlockedCombatArena.java` |
  | 方块保护、友伤、越界、传送门、退出道具 | `BlockedCombat/src/main/java/com/blockedcombat/BlockedCombatSession.java` |
  | `/bc` 命令、帮助与补全 | `BlockedCombat/src/main/java/com/blockedcombat/BlockedCombatCommand.java` |
  | 队伍颜色/羊毛 | `BlockedCombat/src/main/java/com/blockedcombat/TeamColor.java` |
  | 显示名 / 图标 / 颜色 | `BlockedCombat/src/main/resources/plugin.yml` 的 `minigame:` 段 |
  | 默认配置（生命/时限/方块池/战利品） | `BlockedCombat/src/main/resources/config.yml` |
- **常见坑**：
  - **等待点必须在区域外**：本游戏会填满整个区域，等待点在区域内会被埋；`join/start/build` 都会拒绝并提示。
  - **FFA 出生点不够**：`/bc spawn auto <人数>` 重新生成；队伍模式只需要「队伍数」个出生点。
  - **`/bc build` 会覆盖整个区域**：确认框选的是专用场地；生成时 OP 不能站在区域里。
  - **改配置不生效**：`blocks`/`lives`/`game-seconds` 下一局生效；区域/出生点改动后要 `/bc build`。
  - **编辑原模板**用 `/gw load <模板目录名>` 和 `/gw tp <模板目录名>`。房间世界随对局回收。
- **验证方法**（新服第一次上线）：
  1. `/bc create test` → `/bc pos1`、`/bc pos2` 框一个约 `30×15×30` 的区域 → `/bc spawn auto 4` → 区域外 `/bc lobby` → `/bc build`：控制台/聊天提示生成完成，原地应出现整块随机方块地图。
  2. `/bc mode team`、`/bc teams 4`、`/bc save`；登记地图后，两名玩家 `/bc join test`，OP 右键开始纸或执行 `/hub start <房间>`。
  3. 3 秒倒计时后两人被传进不同出生口袋、生存模式、60 级、背包空；动作栏显示生命/击杀，右侧计分板显示队伍生命。
  4. 挖方块应有正常掉落；同队互打应被取消；被打死扣 1 命并在出生点复活（带抗性）；3 命用完转旁观并传送到观战点。
  5. 一队全员淘汰 → 公屏「全员淘汰」；只剩一队 → 结算并回大厅；`/bc stats <玩家>` 的胜场/击杀/死亡/局数应增加。
  6. 切 `/bc mode ffa` 再开一局：最后活着的玩家获胜；时间到按剩余生命/击杀排名。
  7. 重启服务器 → `/bc list` 场地仍在、`built` 仍为 true；`/hub games` 应能看到 **惊天矿工团**。

2026-12-05 的交付包没有惊天矿工团的场地配置。上线前需要登记正式地图并验证队伍对抗与大区域填图。
