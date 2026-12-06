# GameWorlds

多世界底层托管插件（`v1.3.0`，Paper 26.2 / Java 25）。负责托管持久世界的启动加载与 gamerule 套用，以及模板世界（`tmpl_*`）和房间实例（`room_*`）的原子命令接口（D19 / D24）。

> 依赖 `MiniGameLib` 的 `WorldNames` 与 `RoomManager`；开服时仅加载 `config.yml` 中 `enabled: true` 且**不以 `tmpl_` 开头**的持久世界，模板世界均按需加载。

## 命令一览

主命令：`/gw`（别名 `/gworlds`、`/world`；管理员操作需 `gameworlds.admin`，默认 OP）。

| 命令 | 说明 |
| --- | --- |
| `/gw list` | 列出所有已加载世界（`[托管]`/`[普通]`）及配置中未加载世界（`[模板]`/`[持久·未加载]`） |
| `/gw create template <名> [void]` | 创建模板世界（自动补 `tmpl_` 前缀，不自动加载；拒绝 `room_`/`world_`） |
| `/gw create persist <名> [void]` | 创建持久世界（不补前缀，开服自动加载；拒绝 `tmpl_`/`room_`） |
| `/gw create room <模板键> [房间名]` | 委托 `RoomManager.createAsync` 从模板实例化一个房间世界 |
| `/gw create no-preserve-world <名> [void]` | 绕过前缀约束建世界（2 分钟内连续输入 3 次确认生效） |
| `/gw load <世界>` | 按需加载配置中未加载的世界（含 `tmpl_*` 模板） |
| `/gw tp <世界>` | 传送至目标世界出生点（若为已登记的未加载世界则自动加载） |
| `/gw close [template] <tmpl_名>` | 编辑完模板后保存并卸载该空模板世界 |
| `/gw delete [template\|persist\|room\|no-preserve-world] <名> [confirm]` | 删除空世界（`room_` 委托 `RoomManager.delete`；拒绝删除非空或非托管世界） |
| `/gw rules <世界>` | 查看已加载世界当前生效的 gamerule |
| `/gw global <规则> <值>` | 向全部启用的托管世界批量应用并持久化规则（`keep-inventory` / `pvp` / `difficulty` / `mob-spawning` / `weather-cycle` / `fire-spread` / `mob-griefing` / `fixed-time`） |
| `/gw reload` | 重载 `config.yml` 并重新套用规则（自动跳过 `tmpl_*`） |

## 典型模板编辑流程

```text
/gw tp tmpl_lbw          # 自动加载并传送到模板世界
... 编辑地图 / 方块 ...
/hub                     # 先离开该世界，确保世界内无人
/gw close tmpl_lbw       # 保存并卸载模板
```

世界命名与房间架构详见 [房间与世界架构.md](../docs/房间与世界架构.md)。
