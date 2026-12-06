# LuckyPillar（幸运之柱）

> 房间化独立小游戏（`v1.10.0`，key `luckypillar`，接入 `GameSession` + `RoomManager`，0 `@EventHandler`）。

## 玩法规则

- 开局全员空背包传送到环形排布的哭泣黑曜石柱顶（默认 `pillar-depth: 30` 格高，中心柱底铺 3×3 草方块平台）；每 `loot-interval`（默认 2s）按类别权重（武器/工具/装备/方块/食物/生物蛋/其他，已排除凋零/末影龙/监守者蛋）发放 1 件随机物品，装备有 `loot-enchant-chance`（默认 35%）附带 1 个低阶附魔；三叉戟/重锤/钓鱼竿耐久上限为 1（一次性）。
- 顶部 Boss 条显示下次发物品倒计时及天灾预警；OP 可用 `/lp ban` 永久禁用手持物品（写入 `loot-banned-items`）。
- 世界边境墙开局位于柱环外 `shrink-start-gap`（默认 20）格，延迟 `shrink-delay-seconds`（默认 60s）后线性收缩，圈外侵蚀方块并扣血；全程交替降临 **箭雨 / 苦力怕雨**（提前 5s 预警；箭雨圈内随机撒落；苦力怕免摔落伤害，落地靠近存活玩家 4 格内才点 2s 引信，会炸毁方块）。
- 缩圈至半径 2 进入终局，于柱子半高中心刷新 1 只凋零；死亡与跌入虚空均掉落全套背包并自动重生转旁观；最后 1 人夺冠，展示 8s 后回城，冠军记入 `players.yml`（`games.luckypillar.firsts`）。

## 命令（`/luckypillar`，别名 `/lp`、`/lpz`、`/lucky`；注意避免与 LuckPerms `/lp` 冲突）

- 玩家：`join [场名]`、`leave`、`list`、`stats [玩家]`、`help`
- 管理员（`lp.admin` / OP）：`create`、`remove`、`rename`、`setup`、`setup-exit`、`center`、`lobby`、`save`、`preview`、`start`、`stop`、`reload`、`ban [材料]`、`unban [材料]`、`banlist`、`stats reset`

## 架构与关键文件

- 运行模式：从独立的虚空模板 `tmpl_lp`（地图「虚空」，与幸运起床的 `tmpl_lbw` 分离）实例化房间世界，经 `LuckyPillarSession` 按房间隔离，0 `@EventHandler`；对局结束房间自动销毁。

| 职责 | 文件 |
| --- | --- |
| 框架会话与伤害/死亡掉落/交互/方块事件 | `LuckyPillarSession.java` |
| 状态机、缩圈、天灾、Boss 条与结算 | `LuckyPillarManager.java` |
| 柱阵生成、方块集合与清场 | `LuckyPillarArena.java` |
| 随机物品池、黑名单、附魔与一次性耐久 | `LuckyPillarLoot.java` |
| 命令与配置 | `LuckyPillarCommand.java`、`src/main/resources/config.yml` |

## 配置要点（`plugins/LuckyPillar/config.yml`）

- `min-players`、`max-players`、`pillar-depth`、`pillar-spacing`、`ring-radius`、`center-platform-radius`
- `shrink-start-gap`、`shrink-delay-seconds`、`shrink-total-seconds`、`shrink-target-radius`、`out-of-zone-damage`、`out-of-zone-grace-seconds`
- `loot-interval`、`loot-weight-{weapon,tool,armor,block,food,spawn-egg,other}`、`loot-enchant-chance`、`loot-enchant-max-level`、`loot-banned-items`、`loot-bossbar`
- `disaster-interval`、`disaster-countdown-seconds`、`pvp`、`final-max-seconds`、`arenas.<名>`（`tpl:lp` 令牌，地图规则需 `keep-inventory: false` 与 `mob-griefing: true`）
