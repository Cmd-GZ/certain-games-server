# AnimalSlaughter（动物屠宰）

> 房间化派对子游戏（`v1.5.0`，key `animalslaughter`，接入 `GameSession` + `RoomManager`，0 `@EventHandler`）。

## 玩法规则

- 圆形草方块场地内定时刷新鸡（1 血 +1 分）、猪（2 血 +3 分）、牛（4 血 +5 分），另有 1 血红色 `-50%` 干扰动物（击杀按当前分数百分比扣分，最低扣至 0）。
- 玩家持固定 1 点伤害、无攻击冷却、无横扫之刃的铁剑，动物默认无无敌帧（`mobs.invulnerable-ticks: 0`）且不击退，受击后在原地附近随机乱走；掉落物不可拾取并定时清理。
- 玩家对局内免伤，掉出平台自动传回随机出生点；开局先 3 秒准备倒计时（可移动但不可砍），随后计时 `game-seconds`（默认 60s），按分数降序排前三并记入 `players.yml`（`games.animalslaughter`）与 `ArcadeBridge`。

## 命令（`/animal`，别名 `/as`、`/slaughter`）

- 玩家：`join`、`leave`、`list`、`stats [玩家]`、`help`
- 管理员（`animal.admin` / OP）：`setarena <半径>`（站圆心自动铺草方块圆盘并清理旧盘）、`setlobby`、`addspawn`、`clearspawns`、`genspawns [数量]`、`save`、`start`、`stop`、`reload`、`stats reset`

## 架构与关键文件

- 运行模式：经 `AnimalSlaughterRooms` + `AnimalSlaughterSession` 按房间隔离（D22），模板坐标使用 `tpl:` 令牌，由 `HubCore` 选房 GUI / 派对委派创建与回收（`maps.yml`）。

| 职责 | 文件 |
| --- | --- |
| 多房路由 / 会话与事件处理 | `AnimalSlaughterRooms.java`、`AnimalSlaughterSession.java` |
| 刷怪、计分、乱走、结算与战绩 | `AnimalSlaughterManager.java` |
| 圆形场地与出生点生成 | `AnimalSlaughterArena.java` |
| 命令与补全 | `AnimalSlaughterCommand.java` |
| 配置与元数据 | `src/main/resources/config.yml`、`plugin.yml` |

## 配置要点（`plugins/AnimalSlaughter/config.yml`）

- `min-players` / `max-players` / `game-seconds` / `countdown-seconds`
- `mobs.*`（刷怪周期、各类上限、血量、分值、干扰扣分比例与无敌帧）
- `flee.*`（乱走速度、牛速度、持续时间、范围与换点间隔）
- `sidebar.*`（右侧实时分数栏，支持 `{time}` / `{phase}` / `{name}` / `{score}` / `{kills}`）
- `arena.*`（坐标经 `Worlds` 写 `tpl:` 令牌，用建场命令写入，勿手改）
