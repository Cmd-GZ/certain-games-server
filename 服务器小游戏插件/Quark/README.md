# Quark（粒子枪战）

> 自由混战射线枪战小游戏（`v1.0.4`，key `quark`，**暂缺正式地图，已登记为 I3 待迁移例外**）。

## 玩法规则

- 开局每人发放带 PDC 标记的粒子手枪（默认铁锄头），右键沿准星发射直线粒子弹道（被方块阻挡即停），命中玩家一击必杀并 `+1` 分；左键不发射。
- 玩家无限复活（随机出生点 + 1.5s 无敌，保留枪械），免疫除枪械外的其它伤害；`game-seconds`（默认 90s）结束后按击杀数排第一（并列共同获胜）。

## 命令（`/quark`，别名 `/q`）

- 玩家：`join`、`leave`、`list`、`help`
- 管理员（`quark.admin` / OP）：`start`、`stop`、`setpos1`、`setpos2`、`setlobby`、`addspawn`、`clearspawns`、`save`、`reload`

## 现状与关键文件

- **当前状态**：上游尚未在交付服中建造正式地图（`maps.yml` 中无条目），因此尚未接入 `GameSession` 与 `RoomManager`，保留 `QuarkListener`（11 个 `@EventHandler`，已登记在 [区域裁决设计.md](../docs/区域裁决设计.md) 例外表中）。`QuarkArena` 已支持 `tpl:` 世界解析。待补齐模板地图后按 [游戏插件接入指南.md](../docs/游戏插件接入指南.md) 迁入框架并纳入自动派生菜单。

| 职责 | 文件 |
| --- | --- |
| 射击射线、复活、计分与结算 | `QuarkManager.java` |
| 监听事件（待迁移） | `QuarkListener.java` |
| 场地坐标与边界 | `QuarkArena.java` |
| 命令与配置 | `QuarkCommand.java`、`src/main/resources/config.yml` |
