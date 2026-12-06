# HotPotato（烫手山芋）

> 房间化派对子游戏（`v2.1.0`，key `hotpotato`，接入 `GameSession` + `RoomManager`，0 `@EventHandler`）。

## 玩法规则

- 每回合随机选定持弹者发放 TNT（存活人数 `≥ two-bomb-threshold` 默认 5 时同时 2 只）；持弹者**必须主手拿着 TNT** 攻击同场其他存活玩家才能传弹（手里没 TNT 打人无效）。
- 持弹者获得速度加成，并以**红名（队伍 `hp_tnt`）+ 全身红色粒子壳**高亮（不使用白色原版发光）；对局内免除原版伤害，仅回合归零爆炸（纯粒子/音效，不炸地形）或越出 `pos1/pos2` 边界淘汰转旁观。
- 回合时长按存活人数自适应（`≥8 → 40s`、`4~7 → 30s`、`<4 → 20s`）；最后 1 人夺冠，记录至 `players.yml`（`games.hotpotato.firsts`）并上报 `ArcadeBridge`。

## 命令（`/hotpotato`，别名 `/hp`、`/potato`）

- 玩家：`join <场名>`、`leave`、`list`、`stats [玩家]`、`help`
- 管理员（`hp.admin` / OP）：`create`、`remove`、`edit`、`rename`、`setup`、`setup-exit`、`pos1`、`pos2`、`center`、`lobby`、`joinsign`、`save`、`start`、`reload`、`stats reset`

## 架构与关键文件

- 运行模式：经 `HotPotatoSession` 按房间克隆场地（D22），模板世界 `tmpl_hp`（地图「群系」），事件由框架派发（0 `@EventHandler`）；`saveAll()` 写盘前先 `reloadConfig()`（R2）。

| 职责 | 文件 |
| --- | --- |
| 框架会话与传弹/出圈/保护事件 | `HotPotatoSession.java` |
| 回合计时、分弹、高亮与结算 | `HotPotatoManager.java` |
| 场地范围与配置存取 | `HotPotatoArena.java` |
| 命令与配置 | `HotPotatoCommand.java`、`src/main/resources/config.yml` |

## 配置与注意点

- `min-players`（2）、`max-players`（8）、`two-bomb-threshold`（5）、`arenas.<名>.{pos1,pos2,center,lobby}`（`tpl:hp` 令牌）；
- 历史遗留键 `round-seconds` 代码不读取；中心点与边界底部不要过低，以免正常站位误判出圈。
