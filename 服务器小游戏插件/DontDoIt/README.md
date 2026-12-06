# DontDoIt（不要做挑战）

> 房间化独立小游戏（`v1.4.0`，key `dontdoit`，接入 `GameSession` + `RoomManager` + `ObservedActions`，0 `@EventHandler`）。

## 玩法规则

- 移植自官方 Paper 插件 `NMB-Court-Team/DontDoIt`：每队随机分配一条「禁止词条」（其它队伍在侧边栏可见，自己不可见），做出词条行为则规则生命 `-1`；生命归零淘汰，最后存活的队伍获胜，战绩写入 `players.yml`（`games.dontdoit.firsts`）。
- 支持最多 48 队（`solo-mode: true` 默认单人成队，侧边栏直接显示玩家名与距换词条剩余秒数）；每 120 秒自动轮换词条，支持自定义词条（`/ddi custom`、`/ddi trigger`）、猜词条（`/ddi guess`）与钻石奖惩。
- 内置 145 条 / 29 种类型的中文词条库（`plugins/DontDoIt/criteria.yml`，支持 `*`、`#tag`、`!排除`、`a..b`、`reversed` 与 `disabled: true`）。
- 开局按石层生成地下矿层与基岩并设置世界边界，同时可配开局刷怪、周期刷怪、发光与夜视。

## 命令（`/dontdoit`，别名 `/ddi`、`/byz`）

- 玩家：`join [场地]`、`leave`、`list`、`stats [玩家]`、`custom <文字>`、`guess <队伍> <true|false>`、`trigger <队伍>`、`help`
- 管理员（`ddi.admin` / OP）：`create`、`remove`、`setcenter`、`setarea`、`setlobby`、`setspectator`、`gen`、`savemap`、`rules`、`setpvp`、`save`、`reload`、`start`、`stop`、`change`、`grant`、`setlife`、`settings`、`words`、`selftest`

## 架构与关键文件

- 运行模式：从模板 `tmpl_ddi` 实例化地图「森林」（支持同图多房，收场按 D25 销毁副本）；所有事件由框架派发，词条动作判定通过 `ObservedActions` 在裁决后按归属触发，选队/设置菜单实现 `GameMenu` 按持有者路由。

| 职责 | 文件 |
| --- | --- |
| 框架会话、事件路由与词条观察接入 | `DontDoItSession.java`、`DontDoItManager.java` |
| 对局流程、触发、淘汰、结算与侧边栏 | `Game.java`、`Sidebar.java`、`MatchContext.java` |
| 词条库、匹配器与状态型判定 | `CriterionLibrary.java`、`CriterionMatcher.java`、`PlayerState.java` |
| 地形矿层生成与场地配置 | `ArenaGenerator.java`、`DontDoItArena.java`、`MapBaseline.java` |
| 选队与设置菜单（`GameMenu`） | `TeamSelectMenu.java`、`SettingsMenu.java` |
| 命令与配置 | `DontDoItCommand.java`、`src/main/resources/{config,criteria}.yml` |

## 配置要点（`plugins/DontDoIt/config.yml`）

- 核心开关：`solo-mode`、`max-teams`、`lives`、`criteria-change-seconds`、`start-countdown-seconds`、`custom-criteria-enabled`、`guess-criteria-enabled`、`diamond-behavior-enabled`、`glowing`、`night-vision`、`use-world-border`、`broadcast-server-wide`、`keep-inventory-on-death`。
- 地形与模板：`bedrock-depth`、四组 `*-generation`、`arenas.<名>`（使用 `tpl:ddi` 令牌）。
