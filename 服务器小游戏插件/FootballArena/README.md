# FootballArena（绿茵足球）

> 房间化独立团队竞技小游戏（`v1.11.0`，key `football`，`contract: 1`，接入 `GameSession` + `RoomManager`，0 `@EventHandler`）。

## 玩法规则

- 红蓝两队足球赛（等待期右键红/蓝旗选队，开赛自动平衡至人数差 ≤1）：全员自动穿戴队色皮革胸甲队服、获得队色发光描边（同步挂在主记分板与 `LiveSidebar` 侧边栏板上），第 9 格固定锁死队服展示道具，快捷栏 1–2 为冲刺糖与高跳羽毛（各 5s 冷却）。
- 足球为自研物理的 `BlockDisplay`（重力、反弹、摩擦、随旋转动态计算碰撞箱与防 NaN 零速四元数保护），**任意手持物或空手左键挥手均可踢球**（无实体碰撞推球）。开球阶段由开球方持 1–4 档彩色开球靴出脚，10s 不开自动向对方半场开出。
- **无出界机制**：球撞击 `pos1/pos2` 水平边界隐形墙按 `ball.bounce` 弹回，仅球门区域开口放行；进球后停顿 3s 由失球方重新开球。率先攻入 `goals-to-win`（默认 3）球或 `match-seconds`（默认 300s）领先者胜，平局进 `golden-goal-seconds`（120s）金球加时。胜场写入 `players.yml`（`games.football.{wins,names}`）。

## 命令（`/football`，别名 `/fb`、`/soccer`）

- 玩家：`join <场名>`、`leave`、`list`、`stats [玩家]`、`help`
- 管理员（`fb.admin` / OP）：`create`、`remove`、`rename`、`edit`、`setup`、`setup-exit`、`pos1|pos2|center|lobby|spawn-red|spawn-blue|goal-red-1|goal-red-2|goal-blue-1|goal-blue-2`、`save`、`start`、`joinsign`、`reload`、`stats reset`

## 架构与关键文件

- 运行模式：经 `FootballSession` 按房间隔离（D22 甲类），模板世界 `tmpl_fb`（地图「足球场」），0 `@EventHandler`。
- **R2 写盘保证**：显式保存前先 `reloadConfig()` 仅写 `arenas` / `join-signs` 段，`onDisable` 仅清理展示球实体、不再整份回写配置。

| 职责 | 文件 |
| --- | --- |
| 框架会话与踢球/免伤/队服锁死事件 | `FootballSession.java` |
| 分队、开球、进球、比分板与结算 | `FootballManager.java` |
| 展示球物理、旋转居中变换与反弹 | `FootballBall.java` |
| 道具定义与场地模型 | `FootballItems.java`、`FootballArena.java` |
| 命令与配置 | `FootballCommand.java`、`src/main/resources/config.yml` |

## 建场与配置要点

- 球门选区两角不可落在同一平面，应一角点门线、一角点门线后方 1–2 格，且须与 `pos1/pos2` 边界线重叠/跨过，门后保留实体网墙。
- 主要配置：`goals-to-win`、`match-seconds`、`golden-goal-seconds`、`ball.{material,scale,gravity,drag,ground-friction,bounce,rest-speed}`、`kick.*`、`arenas.<名>`（`tpl:fb`）。
