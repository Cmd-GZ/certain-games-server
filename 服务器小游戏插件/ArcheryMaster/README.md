# ArcheryMaster（箭术大师）

> D26 主城常驻限时射箭设施（`v1.2.0`，key `archery`，`contract: 1`，接入 `GameSession` + `RegionRegistry`，0 `@EventHandler`）。

## 玩法规则

- 主城随时可玩的单人限时射箭：`/archery` 打开 27 格难度菜单（正常 / 困难 / 恶意），各难度拥有独立的靶场区域列表与生成参数。
- 开始后备份当前背包、传至射击位（若配置了 `start`）并发放带 PDC 标记的无限耐久弓箭；局内禁用缩小药水并将 `Attribute.SCALE` 重置为 `1.0`。
- 靶子为仅对本人可见的 `BlockDisplay`（多人并发互不干扰），箭矢经扫掠 `BoundingBox#rayTrace` 判定命中且可连续穿透多个靶子。
- 计分：`区域基础分 + 移动(+1) + 快速(+2) + 缩小(+2)`（三项独立叠加）；时间到 / 退出 / 传送 / 下线 / 死亡 / 飞行 / 切创造旁观 / `/hub` 均结束本局、还原背包并留在原地。
- 成绩写入 `plugins/MiniGameLib/players.yml`（命名空间 `archery`，按难度记录 `best` / `bestAt` / `names`），支持主城翻页式 `TextDisplay` 全息榜。

## 命令（`/archery`，别名 `/am`、`/箭术大师`）

- 玩家：`/archery`（难度菜单）、`normal|hard|evil`、`leave`、`top [难度]`、`stats [玩家]`、`help`
- 管理员（`archery.admin` / OP）：`edit <难度>`（4 件建场工具：木棍选角、下界之星录参数、绿宝石保存、屏障退出）、`regions <难度>`、`region remove|set ...`、`setstart`、`info [难度]`、`reload`、`reset <玩家|all>`、`debug`、`top place|remove [难度]`

## 架构与关键文件

- **D26 常驻形态**：启动时通过常驻会话 `ArcheryVenueSession` 向 `RegionRegistry` 注册各靶场区域（交付服在 `world` 注册 `靶场-1..4`），难度菜单实现 `GameMenu`，所有交互/箭矢/退出事件均由框架派发（0 `@EventHandler`），并与主城其它对局严格遵循 I1 互斥。

| 职责 | 文件 |
| --- | --- |
| 框架常驻会话与事件派发 | `ArcheryVenueSession.java` |
| 单局状态、靶子生成、扫掠命中、全息榜与战绩 | `ArcheryManager.java`、`ArcherySession.java`、`Target*.java` |
| 难度选择菜单（`GameMenu`） | `DifficultyMenu.java` |
| 命令、配置与元数据 | `ArcheryCommand.java`、`ArcherySettings.java`、`src/main/resources/{config,plugin}.yml` |

## 配置要点（`plugins/ArcheryMaster/config.yml`）

- `targets`（刷新间隔、速度、缩小比例/发光色、三项加成）、`difficulties.<normal|hard|evil>.{name,color,enabled,targets,regions}`、`leaderboard.default-difficulty`。
- 建场提示：编辑模式必须先右键绿宝石「保存场地」再退出屏障，否则修改丢弃。
