# DigToBottom（一掘到底）

> 房间化派对子游戏（`v1.8.0`，key `digtobottom`，接入 `GameSession` + `RoomManager`，0 `@EventHandler`）。

## 玩法规则

- 每名玩家分到一根位于 3×3 玻璃筒内的 1 格宽随机方块柱子（同局全员柱体顺序完全一致，相邻层不重复），开局发放无限耐久钻石镐/斧/铲。
- 3 秒冻结倒计时结束后开始向下挖掘（方块不掉落物品/经验，场地取消方块物理防止沙子塌落；玻璃与底部基岩不可破坏，不可挖隔壁坑位）。
- 挖掉最底层方块即到达底部并转旁观；过半玩家完成后剩余时间缩短为 `shorten-seconds`（默认 20s）。全员完成或超时按完成用时 / 已挖深度排前三，写入 `players.yml`（命名空间 `digdown`）并上报 `ArcadeBridge`。

## 命令（`/dig`，别名 `/dgb`、`/digdown`）

- 玩家：`join <场名>`、`leave`、`list`、`stats [玩家]`、`help`
- 管理员（`dig.admin` / OP）：`create`、`edit`、`remove`、`rename`、`center`（站柱底）、`lobby`、`spectator`、`lanes <数>`、`radius <3-64>`、`build`（生成玻璃壳与底基岩）、`save`、`start [场名]`、`stop [场名]`、`reload`、`debug`、`stats reset`

## 架构与关键文件

- 运行模式：经 `DigToBottomSession` 按房间克隆运行时场地（D22 丙类），事件统一由框架裁决（0 `@EventHandler`）；`onDisable` 仅调用 `manager.shutdown()`，不再无保护回写配置。

| 职责 | 文件 |
| --- | --- |
| 会话与方块保护/冻结事件 | `DigToBottomSession.java` |
| 建场、柱体生成、计时与排名 | `DigToBottomManager.java` |
| 场地配置与运行时数据 | `DigToBottomArena.java` |
| 命令与配置 | `DigToBottomCommand.java`、`src/main/resources/config.yml` |

## 建场与配置要点

- 实际每局人数上限为 `min(坑位数 lanes, max-players)`；修改 `pillar.height`、`lanes` 或 `radius` 后须重新执行 `/dig build` 重建玻璃壳。
- `/dig center` 的 Y 坐标为柱子最底层；等待点 `/dig lobby` 放在圆外安全平台；拆场前须先 `/dig remove` 解除玻璃保护。
- 关键配置：`min-players`、`max-players`、`countdown-seconds`、`game-seconds`、`shorten-seconds`、`pillar.{height,materials.wood|pickaxe|shovel}`。
