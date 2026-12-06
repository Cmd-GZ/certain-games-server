# SkyPit（天坑）

> D26 主城常驻公共设施（`v1.2.0`，key `skypit`，接入 `GameSession` + `RegionRegistry`，0 `@EventHandler`）。

## 玩法规则

- 不建模板也不开独立房间：位于主城 `world` 的一块 3D AABB 战斗区。玩家（生存/冒险模式）步入区域自动备份当前背包与状态、发放统一 Kit、开启区域内 PvP 并更新 Tab（仅本人私聊提示，不刷公屏）。
- 走出区域、切换创造/旁观、掉线或点击回主城道具时自动原样归还背包与状态；坑内死亡不掉落物品，击杀者 `+1` 击杀并全服播报。
- 击杀数持久化写入 `plugins/MiniGameLib/players.yml`（`games.skypit.{kills,names}`），支持在主城摆放 `TextDisplay` 前十名悬浮击杀榜。

## 命令（`/skypit`，别名 `/pit`、`/天坑`）

- 玩家：`warp`（传至入口）、`leave`、`stats [玩家]`、`help`
- 管理员（`skypit.admin` / OP）：`region pos1|pos2|info`、`set entry|spawn`、`kit`（54 格可视化装备菜单）、`save`、`reload`、`top` / `top refresh` / `top remove`、`stats reset [玩家]`、`info`

## 架构与关键文件

- **D26 常驻形态**：启动时向 `RegionRegistry` 注册 `skypit @world`，通过 `RegionHooks` 监听玩家进出区域，0→1 自动创建 `SkyPitSession`，→0 自动结束；所有 PvP 仅在天坑区域内局部放行，公共区 PvP 由框架 `RegionEvents` 统一拦截（0 `@EventHandler`）。
- 因走进区域即入局，不出现在主城指南针菜单和 `HubCore/games.yml` 中；`saveAll()` 写盘前先 `reloadConfig()`（R2）。

| 职责 | 文件 |
| --- | --- |
| 框架会话与局部 PvP / 死亡 / 重生处理 | `SkyPitSession.java` |
| 区域判定、背包快照、击杀统计与悬浮榜 | `SkyPitManager.java` |
| 装备菜单序列化 | `Kit.java` |
| 命令与配置 | `SkyPitCommand.java`、`src/main/resources/config.yml` |

## 关键注意点

- 悬浮榜 `TextDisplay` 防写入存档依赖 `config/paper-world-defaults.yml` 中 `chunks.entity-per-chunk-save-limit.text_display: 0`（见 [已知坑.md](../docs/已知坑.md)）。
- 进出区域故意不发公屏加入公告（避免主城进进出出刷屏），仅保留击杀播报。
