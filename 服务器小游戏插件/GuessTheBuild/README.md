# GuessTheBuild（建筑猜猜乐）

> 房间化独立小游戏（`v2.15.0`，key `gtb`，接入 `GameSession` + `RoomManager`，0 `@EventHandler`）。

## 玩法规则

- Hypixel Guess the Build 风格中文猜词小游戏：每轮 1 名玩家任建造者（创造模式），其余玩家旁观并在聊天栏猜词（完整词匹配），建造结束后进入 10 秒评价打分阶段（观众投掷鸡蛋/雪球/烟花/TNT 并在聊天栏输入 `0~10` 打分，TNT 不伤建造者与地板层）。
- **选题与自创词**：从 5 个随机词中选择，或选第 6 项「自创词」（连续输入两次相同词确认）；本轮平均分 `>6` 自动收录进 `words.yml`「自创」分类，`<4` 将该词与建造者加入黑名单。
- **地板商店**：场地西南角村民 NPC（或建造者输入 `/gtb floor`）可一键切换 9 种地板材质；每轮结束自动从快照恢复场地并重置默认橡木原木地板。
- **计分与缩短时间**：按猜中顺序给分 `[20, 15, 10, 5]`，提示前猜中额外 `+5`；半数猜中缩至 30s，2/3 猜中缩至 10s，全员猜中立刻进评价；结算公布猜词榜与建筑评分最高/最低榜，第一名写入 `players.yml`（`games.gtb.firsts`）。
- **语音隔离（可选）**：装有 Simple Voice Chat 时，每间房创建独立的隐藏语音频道，主城观战者自动同步加入/移出，收场时销毁。

## 命令（`/gtb`，别名 `/gb`；快捷退出 `/leave`，别名 `/quit`、`/gtbleave`）

- 玩家：`help`、`info`、`join [场地名]`、`leave`、`theme <1~6|词>`、`floor [1~9]`（仅当前建造者）、`stats [玩家]`
- 管理员（`gtb.admin` / OP）：`start`、`stop`、`reload`、`lobby`、`joinsign`、`list`、`remove`、`floor <npc|sign>`、`setup [wand|save|cancel|clear|info|<场名>]`、`arena <list|add|edit|select|rename|remove|info>`、`word <add|remove|list>`、`blacklist [word] <add|remove|list>`、`stats reset`

## 架构与关键文件

- 运行模式：经 `GTBRooms` + `GTBSession` 支持**同图多房并发**（交付服模板 `tmpl_gtb`，地图「糖果屋」），不再局限于单局；全部事件由框架派发（0 `@EventHandler`），`onDisable` 不回写配置，场地与快照由管理命令即时落盘。

| 职责 | 文件 |
| --- | --- |
| 多房路由 / 会话与事件处理 | `GTBRooms.java`、`GTBSession.java` |
| 轮次、猜词、评价、地板与计分 | `game/GameManager.java`、`game/PlayerState.java` |
| 场地、快照（`arena-<名>.snap`）与选区 | `arena/ArenaManager.java`、`arena/Arena.java`、`arena/WandSession.java` |
| 词库（`words.yml`）与黑名单 | `words/WordManager.java`、`words/Word.java` |
| SVC 语音隔离 | `VoiceChatBridge.java`、`VoiceChatHook.java` |
| 命令与配置 | `command/GTBCommand.java`、`src/main/resources/{config,words}.yml` |

## 配置要点（`plugins/GuessTheBuild/`）

- `config.yml`：`game.*`（人数、轮数、建造/选题/评价时长、高度上限、提示时间、分数梯度、自创词黑白名单阈值、`floor-npc`）、`voice.*`（`enabled`/`channel-name`/`isolated`/`lock`）、`arenas.*`（`tpl:gtb` 令牌）。
- `words.yml`：按分类组织的词库，改完 `/gtb reload` 即生效；发版时务必保留 `arena-*.snap` 快照文件。
