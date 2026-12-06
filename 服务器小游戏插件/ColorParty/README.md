# ColorParty（色盲派对）

> 房间化派对子游戏（`v1.11.0`，key `colorparty`，`contract: 1`，接入 `GameSession` + `RoomManager`，0 `@EventHandler`）。

## 玩法规则

- 每回合将地板按形状拼布（圆环 / 方框 / 十字 / 叉叉 / 菱形 / 实心圆）刷成彩色混凝土，并将「颜色面板」整块刷成目标色；倒计时（默认 `round-seconds: 5`s）结束后非目标色地板全部消失，跌破淘汰线转旁观。
- 颜色种数随回合递增（默认第 1 回合 4 色，每回合 +2，上限 16 色），目标色不连续两回合重复；回合间不传送玩家，最后存活者夺冠，记入 `players.yml`（`games.colorparty.firsts`）并上报 `ArcadeBridge`。

## 命令（`/colorparty`，别名 `/cp`）

- 玩家：`join <场名>`、`leave`、`list`、`stats [玩家]`、`help`
- 管理员（`cp.admin` / OP）：`create`、`remove`、`edit`、`rename`、`setup`（木棍地板 / 品红染料面板 / 金锄头出生点 / 纸等待点 / 绿宝石保存+快照 / 屏障退出）、`setup-exit`、`pos1`、`pos2`、`panel1`、`panel2`、`spawn`、`lobby`、`cutoff`、`save`、`start`、`reload`、`stats reset`

## 架构与关键文件

- 运行模式：经 `ColorPartySession` 按房间克隆场地（D22 丙类），模板世界 `tmpl_colorparty`（地图「玻璃」），0 `@EventHandler`。
- **R2 写盘保证**：显式保存（`saveAll()`）前先 `reloadConfig()` 仅写 `arenas` 段，且 `onDisable` 不再回写配置；对局结束后由框架直接销毁房间世界。

| 职责 | 文件 |
| --- | --- |
| 框架会话与免伤/保护/交互事件 | `ColorPartySession.java` |
| 回合引擎、倒计时、塌陷与结算 | `ColorPartyManager.java` |
| 地板拼布形状算法 | `ColorPartyFloor.java` |
| 场地与 `arena-*.snap` 快照存取 | `ColorPartyArena.java` |
| 命令与配置 | `ColorPartyCommand.java`、`src/main/resources/config.yml` |

## 配置与建场注意点

- `min-players`、`max-players`（12）、`round-seconds`（≥2）、`round-gap-seconds`（≥1）、`start-colors`（4）、`max-colors`（16）、`color-step`（2）、`arenas.<名>`（`tpl:colorparty`）。
- 面板须与地板位于同一世界；非对局状态下执行 `/cp save` 才会采集 `arena-<名>.snap`。
