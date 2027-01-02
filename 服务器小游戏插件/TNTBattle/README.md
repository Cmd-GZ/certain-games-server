# TNTBattle（TNT 对战）

> 房间化多图团队竞技小游戏（`v1.20.3`，key `tntbattle`，接入 `GameSession` + `RoomManager`，0 `@EventHandler`）。

## 玩法规则

等待和开局倒计时内玩家免伤。开局后普通 TNT 的伤害由游戏按距离结算一次，原版爆炸保留地形破坏。交付配置下满血贴身受一发普通 TNT 后还剩 10 点生命。

- 红蓝两队分居互不相连的岛屿（平分队伍，支持最高 100 人，全员按队色发光 + 无粒子夜视）：
  - **槽位 0（锁定）**：TNT 发射器，按冷却自动充能（随时间按 `tnt-ramp` 递增每次获得数），右键抛出破坏区域内方块并按爆心距离造成爆炸伤害与击退（不掉方块掉落物）；
  - **槽位 1（锁定）**：队伍羊毛，每秒补给用于搭桥；可徒手破坏羊毛（掉落）与玻璃类方块（不掉落）；
  - **槽位 8（可挪动）**：64 个牛排；
  - **特殊道具池**（按 `unlock-seconds` 解锁并按权重发放）：烈焰弹（支持脚下自爆起跳免摔伤 `self-launch`）、黑洞炸弹、诱饵炸弹、高爆炸弹、粘性炸药、搭路蛋（跳跃抛掷自动压回脚下地面高度）、天使之赐。
- 死亡或跌破 `void-y` 转旁观，一方团灭即结束，胜场记入 `players.yml`（`games.tntbattle.firsts`）；支持大厅 `TextDisplay` 胜场排行榜（`/tntbattle settop`）。
- **队伍语音（可选，Simple Voice Chat）**：开局为红/蓝队创建互不可听的隔离语音组（可选淘汰留组或切观众组，或 `distance-based` 接近语音）。
- **残局背景音乐**：管理员通过 `MiniGameLib` 的 `NoteRecorder` 录制红石音符盒乐曲（存 `music.yml`），任一队存活 `≤ trigger-team-alive` 时按玩家个人等待室开关（默认关）循环播放。
- 交付服登记 3 张地图：「双岛」（`tmpl_tntbt_twins`）、「废墟」「云间接舷战」（`tmpl_tntbt_ruins`）。

## 命令（`/tntbattle`，单场可省略场名）

- 玩家：`join [场]`、`leave`、`list`、`stats [玩家]`、`top [数量]`、`help`
- 管理员（`tntbattle.admin` / OP）：`create`、`remove <场> confirm`、`pos1`、`pos2`、`setspawn`、`addspawn`、`clearspawns`、`setlobby`、`setvoid`、`setbuildheight`、`setmaxplayers`、`save`、`start`、`stop`、`settop`、`removetop`、`reload`、`music <pos1|pos2|record|stop|play|info|clear|reload>`

## 架构与关键文件

- 运行模式：经 `TNTBattleRooms` + `TNTBattleSession` 按房间隔离（D22），0 `@EventHandler`（音符盒录制走框架 `com.hub.event.NoteRecorder`）；房间收场直接销毁副本，彻底隔离炸毁地形。

| 职责 | 文件 |
| --- | --- |
| 多房路由 / 会话与事件裁决 | `TNTBattleRooms.java`、`TNTBattleSession.java` |
| 对局流程、TNT/羊毛/特殊道具与语音 | `TNTBattleManager.java`、`SpecialItem.java`、`PlayerState.java` |
| 场地注册、配置与音乐系统 | `TNTBattleCore.java`、`TNTBattleArena.java`、`TNTBattleMusic.java` |
| 命令与配置 | `TNTBattleCommand.java`、`src/main/resources/config.yml` |
