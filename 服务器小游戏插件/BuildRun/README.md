# BuildRun（你建我跑）

> 房间化独立小游戏（`v1.9.0`，key `buildrun`，接入 `GameSession` + `RoomManager`，0 `@EventHandler`）。

## 玩法规则

1. **场地复制**：开局按参赛人数沿设定衍生方向（`+x/-x/+z/-z`）分帧复制模板场地（`PlotCopier`），每人一块独立建造区。
2. **建造阶段**（默认 `build-seconds: 180`s）：创造模式，第 1 格工具菜单包含三项：
   - **起终点烈焰棒**：左键方块设起点（刷成绿色羊毛，不得设在地板层），右键方块设终点（刷成粉红色羊毛）；绿/粉羊毛禁止手动放置与破坏。
   - **羊毛效果图鉴**：展示各色羊毛踩踏药水效果（建造期即可试跑），**红色羊毛为死亡方块**（开跑后踩中即淘汰，建造期仅提示）。
   - **完成建造**：起终点均设好后可提前切旁观，全员点完立即进入轮跑阶段。
   - 保护与防作弊：最低一层地板不可破坏/推拉/炸毁；屏障禁放禁拆；建造与跑步期间禁止打开容器、丢弃物品、与可交互方块（按钮/门/箱子/压力板等）或实体交互，掉落物立即清理。
3. **轮流试跑阶段**（每次限时 `run-seconds: 30`s）：
   - 按加入顺序轮到每位建造者：先全员旁观预览建筑 `run-preview-seconds`（默认 3s）→ 建造者本人开跑（传至起点立刻可走/跳）→ 若通过，再由其他选手一起跑（期间终点挂发光轮廓，且跑者可用第 1 格末影之眼隐藏其他玩家，带 150ms 防抖）。
   - **通过判定**：连续站在终点粉红羊毛正上方满 `wool.end-hold-ms`（默认 1000ms）；**失败判定**：碰触地板层、踩死亡方块、跑出场地或超时（建造者未通过时停留 `fail-linger-seconds` 秒后跳过该条）。
4. **双向计分**：跑者每通过 1 条 +1 分；建造者按他人通过率给分（`≥3/4 → 0`、`≥1/2 → +1`、`≥1/4 → +2`、`<1/4 → +3`）。总分最高获胜，战绩写入 `players.yml`（`games.buildrun.firsts`）。

## 命令（`/buildrun`，别名 `/br`）

- 玩家：`join <场名>`、`leave`、`list`、`stats [玩家]`、`help`
- 管理员（`br.admin` / OP）：`create <名>`、`remove <名>`、`edit <名>`、`setup <名>`（`SetupMode` 六件建场道具）、`setup-exit`、`pos1`、`pos2`、`spawn`、`lobby`、`dir <+x|-x|+z|-z>`、`gap <格数>`、`save`、`start [场名]`、`stop [场名]`、`reload`、`stats reset`

## 架构与关键文件

- 运行模式：经 `BuildRunSession` 按房间隔离，0 `@EventHandler`；模板世界 `tmpl_bdr`（地图「红地板」），房间销毁时自动回收复制体；`saveAll()` 写盘前会 `reloadConfig()` 只写 `arenas` 段。

| 职责 | 文件 |
| --- | --- |
| 会话与全部方块/交互/保护事件 | `BuildRunSession.java` |
| 阶段流转、羊毛效果、终点高亮与计分 | `BuildRunManager.java` |
| 场地模板与单块复制体判定 | `BuildRunArena.java`、`BuildRunPlot.java`、`PlotCopier.java` |
| 命令与配置 | `BuildRunCommand.java`、`src/main/resources/config.yml` |

## 建场与配置要点

- 出生点必须落在模板 X/Z 范围内，等待点建议放在复制带外；模板中勿使用绿/粉羊毛。
- 主要配置：`min-players`、`max-players`（0=不限）、`build-seconds`、`run-seconds`、`run-preview-seconds`、`fail-linger-seconds`、`highlight-end`、`floor-tolerance`、`copy-blocks-per-tick`、`max-volume`、`wool.{effect-seconds,refresh-ticks,end-hold-ms,death-blocks,effects}`。
