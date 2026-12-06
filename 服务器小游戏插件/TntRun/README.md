# TntRun（雪塔大作战）

> 房间化派对子游戏（`v2.0.0`，key `tntrun`，显示名 `雪塔大作战`，接入 `GameSession` + `RoomManager`，0 `@EventHandler`）。

## 玩法规则

- 玩家站在多层雪块塔上，开局保护期（`start-grace-ticks: 40`，即 2s）过后，踩踏雪块会在 `fade-ticks`（10 tick）后消失并沿下方雪柱逐层连锁塌陷；另有防蹲人定时扫描。
- 每人持一把效率 V + 不可破坏铁铲：挖雪块获得 1 个雪球；掷出的雪球击中雪块仅消除单格（不连带塌陷），击中玩家产生原版击退无伤害。
- 若设置了最上层中心（`center`），开局以半径 5 格圆阵均匀分配站位（≤12 人不重叠）；跌破 `cutoff-y` 淘汰转旁观，最后 1 人夺冠并写入 `players.yml`（`games.tntrun.firsts`）与 `ArcadeBridge`。

## 命令（`/tntrun`，别名 `/tr`）

- 玩家：`join <场名>`、`leave`、`list`、`stats [玩家]`、`help`
- 管理员（`tr.admin` / OP）：`create`、`remove`、`edit`、`rename`（同步重命名 `.snap`）、`setup`（6 件工具含指南针定圆心）、`setup-exit`、`pos1`、`pos2`、`spawn`、`center`、`cutoff`、`joinsign`、`save`（同步抓取 `arena-<名>.snap` 快照）、`start`、`reload`、`stats reset`

## 架构与关键文件

- 运行模式：经 `TntRunSession` 按房间克隆运行时场地（D22 丙类），模板世界 `tmpl_tr`（地图「TNTRUNround」），0 `@EventHandler`；`saveAll()` 写盘前先 `reloadConfig()`（R2），且房间结束自动销毁副本。

| 职责 | 文件 |
| --- | --- |
| 框架会话与移动/挖雪/雪球事件 | `TntRunSession.java` |
| 塌陷队列、圆阵传送、结算与快照恢复 | `TntRunManager.java` |
| 场地范围、圆阵站位与 `arena-*.snap` 存取 | `TntRunArena.java` |
| 命令与配置 | `TntRunCommand.java`、`src/main/resources/config.yml` |

## 配置与建场注意点

- `min-players`、`max-players`（12）、`fade-ticks`（10）、`start-grace-ticks`（40）、`camp-check-ticks`（20）、`arenas.<名>`（`tpl:tr` 令牌）；
- 建场时须站在最上层雪面正中央设 `center`，并确保 `pos1/pos2` 水平尺寸大于圆阵直径（≥11×11）；非对局状态下执行 `/tr save` 生成快照，发版务必携带 `arena-*.snap`。
