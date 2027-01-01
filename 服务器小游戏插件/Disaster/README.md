# 末日降临 · Disaster 1.1.0

已接入 `GameSession` 和独立房间世界。2027-01-01 主线服没有这个插件和正式场地。仓库默认 `arenas.yml` 为空，交付服保留现有游戏清单。试跑地图和临时点位见[上游适配计划](../docs/上游适配计划.md)。

## 玩法与指令

默认 2 至 12 人，开场倒计时 3 秒，开局 10 秒后首次抽灾难，之后每隔 15±5 秒抽取。最多同时存在两种有时限灾难，常驻灾难另计。玩家可在等待时投票选择一心、开启 PvP、随机交换等规则。淘汰后旁观，剩余一人或到达 300 秒时结算。

| 操作 | 指令 |
| --- | --- |
| 列出已配置地图和已有房间 | `/disaster list` |
| 进入已有房间或创建新房 | `/disaster join [房间号或地图键]`、`/disaster create <地图键或 random>` |
| 离开、查看战绩 | `/disaster leave`、`/disaster stats [玩家]` |
| 主持人或管理员开局 | `/disaster start [房间号]` |
| 管理员终止、重载、重置战绩 | `/disaster stop <房间号>`、`/disaster reload`、`/disaster stats reset <玩家>` |

`/dm` 和 `/doom` 是别名。管理权限为 `disaster.admin`。等待和开局仍可走 `/hub`。有对局或异步建房请求时禁止重载。

## 接入新场地

1. 将每张比赛地图发布成独立的 `tmpl_*` 模板，在 `MiniGameLib/templates.yml` 登记。流体、爆炸、方块变动和临时实体都可能影响整张图，比赛世界只允许一个比赛区域。等待世界可以另设。
2. 在 `MiniGameLib/maps.yml` 的 `maps.disaster` 下登记地图键、`entry` 和 `worlds`。入口同时用作等待点。对虚空模板设置 `policy: {void-world: 'true'}`。比赛世界允许 PvP，由会话根据投票和狼人规则裁决，建议关闭自然生物生成。区域的 `game` 为 `disaster`，坐标须包括可到达的全部地面和上方活动空间。
3. 在 `plugins/Disaster/arenas.yml` 中按**比赛区域名**登记出生点和可选观战点，格式见[配置示例](src/main/resources/arenas.yml)。出生点写 `tpl:<模板键>,x,y,z,yaw,pitch`，必须在比赛区域内。按最大人数准备分散的落脚点，检查头顶净空、边缘和回场路径。
4. `config.yml` 控制人数、节奏、投票和掉落，`disasters.yml` 控制灾难参数和文案。可在 `arenas.<区域名>` 下按场覆盖。`party-mode` 控制五种特殊灾难进入候选池，与街机派对的编排无关。
5. 首次部署时将插件和登记文件一起放入停服副本，检查 `/hub doctor` 的契约、入口和目录。先用 `/hub create disaster <地图键>` 验证指定地图，再验随机选图、同图双房、退出和收场。战绩归 `MiniGameLib/players.yml` 的 `games.disaster` 管理。

## 维护

- `DisasterSession` 接入等待、开局和事件裁决。退出与销毁经 `GameSession.end` 收场，管理终止不计分。`DisasterManager` 以房间号隔离对局。
- `DisasterRegistry` 注册灾难。每次激活使用独立的 `DisasterContext` 管理计时、实体和玩家效果。新增灾难应同时更新注册表、配置和 `DisasterRulesCheck`。
- `tools/selfcheck.sh` 检查投票、候选池、实例独立性及场地覆盖参数。验收时还要检查玩家实际进入另一款游戏后的飞行权限、边界、天气和属性。
