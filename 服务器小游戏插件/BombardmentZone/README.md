# BombardmentZone（轰炸区）

> 房间化派对子游戏（`v1.1.0`，key `bombard`，接入 `GameSession` + `RoomManager`，0 `@EventHandler`）。

## 玩法规则

- 海盗船上的预设炮口向不规则小岛发射直线炮弹（`BlockDisplay` 黑色羊毛 + 烟雾粒子），撞击实体方块或到达目标点触发纯视觉爆炸（不破坏地形，粒子随 `explosion-radius` 缩放）。
- 玩家最大生命值设为 2（一颗心）、饱食度锁定满，取消所有原版伤害；仅被炮弹爆炸（球形半径默认 3.5 格）命中或落水（`isInWater()`）淘汰转旁观，停局/收场自动恢复最大生命值至 20。
- 开局 `phases.late-start-seconds`（默认 90s）后进入「饱和轰炸」阶段，发射间隔缩短且多炮口齐射；最后存活者（或超时存活者并列）获胜，按淘汰倒序补足前三名，记入 `players.yml`（`games.bombard`）并上报 `ArcadeBridge`。

## 命令（`/bombard`，别名 `/bz`、`/bombardzone`）

- 玩家：`join`、`leave`、`list`、`help`
- 管理员（`bombard.admin` / OP）：`pos1`、`pos2`、`setspawn`、`addspawn`、`clearspawns`、`setlobby`、`setground [Y]`、`addcannon`（记录眼睛位置）、`cannons`、`clearcannons`、`scan`（统计露天落点数）、`setlate <秒>`、`save`、`start`、`stop`、`reload`、`debug`

## 架构与关键文件

- 运行模式：经 `BombardmentZoneSession` 按房间隔离，事件由框架派发；单局与派对委派模式自动区分回城控制权。

| 职责 | 文件 |
| --- | --- |
| 会话与框架事件处理 | `BombardmentZoneSession.java` |
| 阶段切换、炮弹弹道、爆炸与结算 | `BombardmentZoneManager.java` |
| 场地、炮口与露天落点扫描 | `BombardmentZoneArena.java` |
| 命令与配置 | `BombardmentZoneCommand.java`、`src/main/resources/config.yml` |

## 建场与配置要点

- 落点仅扫描 `pos1/pos2` XZ 范围内正上方为空气且方块在 `landing.materials` 里的表面；海盗船建议置于选区外或不使用落点列表中的材质，炮口放在船沿外侧以免发射即自爆。
- 关键配置：`phases.*`、`shell.{material,size,speed,teleport-duration-ticks,explosion-radius}`、`landing.materials`、`arena.*`（`tpl:` 令牌）。
