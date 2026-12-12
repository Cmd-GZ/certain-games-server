# MurderMystery（密室杀手）

> 房间化多图推理竞技小游戏（`v1.15.1`，key `murdermystery`，接入 `GameSession` + `RoomManager`，0 `@EventHandler`）。

## 玩法规则

- **阵营与角色**（默认最少 3 人开局）：随机分配 1 名杀手、1 名侦探、1 名猎人，其余为无辜者（侦探与猎人属无辜者阵营）；三个职业各自独立累计权重防非洲人（存在 `role-history.yml`），且杀手禁止连庄。
- **选择出生点**。入队后按房间异步加载区块，分批扫描金块。若提前开局，扫描完成后会重新检查玩家人数和房间归属。玩家优先落在不同金块上，多出的玩家使用金块附近的安全位置。若找不到足够的安全位置，玩家留在等待区。
- **开局两段倒数**。所有人先手持第 5 格商店绿宝石（不暴露身份）→ 第一段 3-2-1 公布各自身份（计时开始）→ 第二段 3-2-1 发放职业装备至第 1 格（不切换手持槽）。局内所有发放武器均不可破坏，且杀手铁剑 / 追踪指南针 / 猎人弓不可丢弃。
  - **杀手**：铁剑近战无冷却一击必杀（每杀一人锋利 +1 上限 5），右键飞剑（铁剑外形，5s 冷却）；第 9 格追踪指南针自动锁定最近存活好人；最后 `endgame-reveal.seconds`（默认 60s）仅向杀手本人绘制指向存活好人的粒子线；杀光所有无辜者获胜（无刀击杀获胜自动授予 `PlayerTitles` 头衔「无声之刃」`mm_no_knife`）。
  - **猎人**：原版无限箭「猎人之弓」，射中杀手一击必杀、误伤好人两人同归于尽；猎人死亡时弓发光掉落（杀手不可拾取，好人可捡起接力）。
  - **侦探**：每 `detective-stone-seconds` 自动获得一颗「真理之石」，右键打开头颅选择菜单或左键直点玩家探测身份（杀手变红石块、无辜者变钻石块）。
- **金锭与商店**：定时在扫描缓存的金块上循环刷新金锭，玩家死亡掉落金锭；右键绿宝石购买一击必杀弩、箭、一次性定身「留人剑」、真理之石、「死亡名单」（死亡不刷公屏，仅本人收到提示与原地 `Mannequin` 尸体，可用 `/mm watch` 头颅菜单传送观战）与断头饭。
- **地图机关与拓展道具**：
  - **售货机**（钻石块 + 按钮，消耗金锭按权重出货，如 **GT 混沌汽水** 10 种随机事件、杀手专属 **RPG** 导弹）；
  - **传送器**（拉杆 + 落点，消耗金锭按场地隔离随机传送）；
  - **老虎机**（拉杆，消耗金锭抽金锭奖惩或 30 秒可传递「烫手山芋」）；
  - 选区内告示牌仅管理员可编辑。
- **结算**：杀手被消灭或超时（`game-seconds`）→ 无辜者胜；无辜者全灭 → 杀手胜；结算停留 3 秒（已淘汰者保持旁观）后统一回主城，战绩写入 `players.yml`（`games.murdermystery.{wins,kills}`）。
- **Simple Voice Chat 集成（可选）**：等待室放行大厅公共组，开局踢出并禁止建组/入组（保持距离衰减麦）；被淘汰后自动拉入隐藏的「死者频道」（默认 `NORMAL`，死者全图互通且可听附近活人，但活人听不见死者，无法中途退组）。
- **交付服地图（4 张）**：「圣诞工厂」（`tmpl_mm_xft`）、「档案室顶层」（`tmpl_mm_arch`）、「别墅」（`tmpl_mm_villa`）、「恐怖游轮」（`tmpl_mm_ship`）。

## 命令（`/murdermystery`，别名 `/mm`、`/murder`）

- 玩家：`join <场名>`、`leave`、`list`、`stats [玩家]`、`watch`（淘汰后打开存活玩家传送菜单）、`help`
- 管理员（`mm.admin` / OP）：`create`、`remove`、`rename`、`edit`、`setup`、`setup-exit`、`pos1|pos2|center|lobby`、`save`、`start`、`joinsign`、`goldblocks <场名>`、`vending <add|remove|list>`、`teleporter <add|remove|list|point>`、`slot <add|remove|list>`、`rooms`、`reload`、`stats reset`

## 架构与关键文件

- 运行模式：经 `MurderMysteryRooms` + `MurderMysterySession` 按房间隔离（D22），含按房隔离的死者语音频道；0 `@EventHandler`；`saveAll()` 写盘前先 `reloadConfig()`（R2）。

| 职责 | 文件 |
| --- | --- |
| 多房路由 / 会话与全部事件裁决 | `MurderMysteryRooms.java`、`MurderMysterySession.java` |
| 核心流程、角色、商店、击杀与结算 | `MurderMysteryManager.java`、`MurderMysteryArena.java` |
| 道具与机关系统 | `MurderMysteryItems.java`、`MurderMysteryMechanisms.java` |
| 观战与真理之石菜单 | `WatchMenuHolder.java`、`TruthMenuHolder.java` |
| SVC 语音桥接 | `VoiceChatBridge.java`、`VoiceChatHook.java` |
| 命令与配置模板 | `MurderMysteryCommand.java`、`src/main/resources/{config,items,mechanisms,rooms}.yml` |

## 配置文件说明（`plugins/MurderMystery/`）

- `config.yml`：人数、时长、商店价格、职业概率权重、`endgame-reveal`、`voice-chat` 与场地坐标（`tpl:` 令牌）；
- `items.yml`：道具总表（`items.<id>`，`murderer-only` 控制杀手专属）与 `effects.gt-soda` 10 种事件参数；
- `mechanisms.yml`：售货机、传送器、老虎机价格/冷却/货物与效果权重；
- `rooms.yml`：按场地覆盖金锭刷新间隔/数量与死亡掉落数（`/mm rooms` 查看）；
- `mechanisms-data.yml` / `role-history.yml`：运行时自动维护数据（按机关类型与场地分组，切勿用开发机测试数据覆盖线上登记）。

## 道具与机关改动同步清单

修改或新增道具 / 机关时必须同步以下四处，不可只改 Java：
1. `items.yml` 中补齐 `items.<id>` 定义（以及 `murderer-only` 阵营限制）；
2. `mechanisms.yml` 中补齐对应获得渠道与权重（`vending.goods` 或 `slot-machine.effects`），不要把价格/权重写死在代码中；
3. 新增 `type` 时同步在 `MurderMysteryItems#configuredItem` 的 `switch` 中增加分支；
4. 同步更新线上配置模板与本 README。
