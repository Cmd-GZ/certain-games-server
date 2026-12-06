# DuelArena（单挑 PvP）

> 房间化多图独立小游戏（`v1.12.0`，key `duel`，接入 `GameSession` + `RoomManager`，0 `@EventHandler`）。

## 玩法规则

- 每场 2 人配对（满 2 人立即触发开局，队列有 OP 时等 OP 手动开；保留开局 3 秒无敌读秒），双方共用该场地预设的 Kit 与开局药水效果。
- 支持风弹击退爆炸、场战绩牌 / 加入牌 / 总胜场榜告示牌；一方死亡、出界或退出即结算，胜场写入 `players.yml`（`games.duel.wins.{per-arena,total}`）。
- 交付服登记 4 张地图：「重锤」「梅花桩」（模板 `tmpl_duel_mace`）、「相扑」「PotPVP」（模板 `tmpl_duel_sumo`）。

## 命令（`/duel`，别名 `/pvp`、`/1v1`）

- 玩家：`join <场名>`、`leave`、`list`、`stats [玩家]`、`help`
- 管理员（`duel.admin` / OP）：`create`、`edit`、`setup`（木棍/金锄头/绿宝石 Kit/酿造台药水/纸保存/屏障退出）、`setup-exit`、`pos1`、`pos2`、`spawn1`、`spawn2`、`lobby`、`kit`、`effect`、`save`、`remove`、`rename`（同步迁移分场战绩与告示牌）、`info`、`sign`、`joinsign`、`topsign`、`start`、`reload`、`stats reset`

## 架构与关键文件

- 运行模式：经 `DuelSession` 按房间克隆运行时场地（D22 甲类），所有战斗/爆炸/退出床防放置/重生事件均由框架派发（0 `@EventHandler`）；`saveAll()` 写盘前会 `reloadConfig()` 避免覆盖手改项（R2）。

| 职责 | 文件 |
| --- | --- |
| 框架会话与伤害/风弹/交互事件 | `DuelSession.java` |
| 配对、开局、Kit、药水、告示牌与战绩 | `DuelManager.java` |
| 场地数据结构与 Kit 序列化 | `DuelArena.java`、`Kit.java` |
| 命令与配置 | `DuelCommand.java`、`src/main/resources/config.yml` |

## 关键注意点

- 风弹击退依赖 `config/paper-world-defaults.yml` 中 `environment.disable-explosion-knockback: false`；
- 退出红床带 PDC 标记 `duel-leave-bed`，交互和放置事件均取消以防误放；
- 告示牌键采用整数方块坐标 `世界,x,y,z`，重命名场地请用 `/duel rename` 以同步迁移战绩。
