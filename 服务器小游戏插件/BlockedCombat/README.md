# BlockedCombat（惊天矿工团）

> 速查卡（AI 先读这里，别先读源码）

- **一句话职责**：OP 框一个长方体区域，每局开始用随机方块把它填满；玩家出生在区域内部的 3×3×2 小口袋里，挖矿、找矿石/工作台/铁砧/木桶（木桶里有下界升级模板等），自由发育后混战。默认 **4 队对抗**，也可切 **单人混战**；每人有可配置生命数，用完转旁观；最后还有存活玩家的队伍/玩家获胜，时间到按剩余生命与击杀排名。命令 `/bc`（别名 `/kbg`），显示名 `惊天矿工团`。
- **玩法来源**：籽岷 2016《惊天矿工团》+ Gitee PartyGames 的 `src/Blocked` 模块（Bedrock 脚本版）。网上没有现成的 Paper 插件，本品按那套规则用 MiniGameLib/HubCore 重写。
- **入口 / 主流程**：`BlockedCombatPlugin#onEnable` → `BlockedCombatManager#load`（读 `arenas` + `PlayerStats` 命名空间 `blockedcombat`，40 tick 后 `registerGame`）→ 等待室 `WaitCountdown` → `#start`（校验人数/出生点 → `StartCountdown` → 分队/分出生点 → 把玩家放等待点）→ `#beginFill`（分批随机填充 + 出生点附近安全方块 + 木桶战利品）→ `#beginLive`（传送进出生口袋、生存模式、60 级、清背包、开计时）→ 死亡 `#handleDeath`（扣命、击杀统计、复活/旁观）→ `#checkElimination` → `#endGame`（排名、写战绩、回大厅、恢复世界规则）。
- **场地怎么建（OP）**：
  1. `/bc create <场名>`（自动进入编辑）；
  2. 站到长方体两个对角，分别 `/bc pos1`、`/bc pos2`（同一个世界，体积上限 `max-volume`）；
  3. 站到想要的深度，`/bc spawn auto 4` 自动在区域内生成一圈出生点；也可以每个位置 `/bc spawn add`。**队伍模式需要 ≥ 队伍数 个出生点，FFA 需要 ≥ 人数 个**（每局人数少时队伍数会自动减少）；
  4. ` /bc lobby ` 设等待点（**必须在区域外**，不然开局会被方块埋住）；可选 `/bc spectator` 设观战落点（默认区域上方 8 格）；
  5. `/bc mode team|ffa`、`/bc teams 2-4`（默认 4，人数少时自动减少）；
  6. `/bc build` 生成一张随机预览图（会清空并覆盖区域内所有方块，站里面会被拒绝）；满意后 `/bc save`。
- **命令**：`/bc`（别名 `kbg`）—— 玩家：`join <场名>`、`leave`、`list`、`stats [玩家]`、`help`；管理（`isOp()` 或权限 `bc.admin`）：`create`、`edit`、`remove`、`rename`、`pos1`、`pos2`、`spawn add|auto <数量>|clear|list`、`lobby`、`spectator`、`mode`、`teams`、`build`、`save`、`start [场名]`、`stop [场名]`、`reload`、`stats reset`。
- **配置**：`server/plugins/BlockedCombat/config.yml`（源码模板 `BlockedCombat/src/main/resources/config.yml`）——
  `min-players`（默认 2）、`max-players`（默认 8）、`lives`（默认 3）、`game-seconds`（默认 600，0 = 无时限）、`respawn-protection-seconds`、`fill-blocks-per-tick`、`max-volume`、`max-barrels`、`safe-radius`、`region-margin`、`blocks`（Material: 权重）、`safe-blocks`、`barrel-loot`、`countdown.*`。
  - 关服时 `shutdown()` 会把 `arenas` 段写回 `config.yml`（先 `reloadConfig`，不会覆盖面板里手改的全局项）；**运行中改线上配置会被旧值写回**，按工程约定先停服再覆盖。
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
  | 方块保护、友伤、越界、传送门、退出道具 | `BlockedCombat/src/main/java/com/blockedcombat/BlockedCombatListener.java` |
  | `/bc` 命令、帮助与补全 | `BlockedCombat/src/main/java/com/blockedcombat/BlockedCombatCommand.java` |
  | 队伍颜色/羊毛 | `BlockedCombat/src/main/java/com/blockedcombat/TeamColor.java` |
  | 显示名 / 图标 / 颜色 | `BlockedCombat/src/main/resources/plugin.yml` 的 `minigame:` 段 |
  | 默认配置（生命/时限/方块池/战利品） | `BlockedCombat/src/main/resources/config.yml` |
- **常见坑**：
  - **等待点必须在区域外**：本游戏会填满整个区域，等待点在区域内会被埋；`join/start/build` 都会拒绝并提示。
  - **FFA 出生点不够**：`/bc spawn auto <人数>` 重新生成；队伍模式只需要「队伍数」个出生点。
  - **非 OP 挖不动方块**：GTB 在 NORMAL 全局取消非 OP 的方块破坏；本插件在 HIGHEST 对「场内 + 对局中 + 参赛者」显式放行（同 DigToBottom），场地外仍归 GTB 管。
  - **`/bc build` 会覆盖整个区域**：确认框选的是专用场地；生成时 OP 不能站在区域里。
  - **改配置不生效**：`blocks`/`lives`/`game-seconds` 下一局生效；区域/出生点改动后要 `/bc build`；运行中手改线上 `config.yml` 会在关服时被内存值覆盖。
  - **场地方块在非对局期间受保护**（挖不动），想清理先 `/bc remove <场名>` 把场地从插件里删掉。
  - **没装 HubCore 也能跑**：HubAPI 调用是空操作，但 `/bc` 命令和规则不受影响。
- **验证方法**（新服第一次上线）：
  1. `/bc create test` → `/bc pos1`、`/bc pos2` 框一个约 `30×15×30` 的区域 → `/bc spawn auto 4` → 区域外 `/bc lobby` → `/bc build`：控制台/聊天提示生成完成，原地应出现整块随机方块地图。
  2. `/bc mode team`、`/bc teams 4`、`/bc save`；两名玩家 `/bc join test`，OP 右键开始纸。
  3. 3 秒倒计时后两人被传进不同出生口袋、生存模式、60 级、背包空；动作栏显示生命/击杀，右侧计分板显示队伍生命。
  4. 挖方块应有正常掉落；同队互打应被取消；被打死扣 1 命并在出生点复活（带抗性）；3 命用完转旁观并传送到观战点。
  5. 一队全员淘汰 → 公屏「全员淘汰」；只剩一队 → 结算并回大厅；`/bc stats <玩家>` 的胜场/击杀/死亡/局数应增加。
  6. 切 `/bc mode ffa` 再开一局：最后活着的玩家获胜；时间到按剩余生命/击杀排名。
  7. 重启服务器 → `/bc list` 场地仍在、`built` 仍为 true；`/hub games` 应能看到 **惊天矿工团**。
- **未确认 / TODO**：
  - 本轮只做了编译 + `verify.ps1`，**没有真机启动测试**（本地服务器正在运行，未重启）：首次上线请按上面 7 步走一遍。
  - 主城菜单入口已写进 `新服务器小游戏插件/HubCore/config.yml` 的 `games` 与 `menu.items['26']`，需要随 HubCore 配置一起上传并在停服后重启才生效。
  - 大规模区域（接近 `max-volume`）的实际填图耗时未实测；默认 4096 格/tick，30 万格约 73 tick。
