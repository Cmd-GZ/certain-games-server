# PlayerTitles

Paper 26.2（Java 25）玩家头衔系统（`v1.5.1`）：支持头顶与聊天栏头衔显示、头衔选择菜单、镀金/变体头衔、募捐感谢名单专属自定义称号，以及管理员在线编辑。

## 对外服务契约

通过 Bukkit `ServicesManager` 暴露 `com.example.playertitles.api.TitleProvider`：
- `MiniGameLib`（`GameTitles`）、`JoinQuitDisplay-26.2`、`JoinQuitBroadcast`、`CloudWalk`、`MurderMystery` 等均通过该服务或反射读取玩家当前装备的头衔（无硬依赖，缺省安全降级）。
- 玩家回到 `nametag.lobby-world`（默认 `world`）时会自动重刷头顶头衔，防止被小游戏计分板顶掉。

## 命令与权限

主命令：`/titles`（别名 `/titlemenu`、`/tmenu`）

| 命令 | 权限 | 说明 |
| --- | --- | --- |
| `/titles` / `/titles menu` | `playertitles.use`（默认全员） | 打开头衔选择菜单（主城默认同时发放在快捷栏 slot 8 的下界之星） |
| `/titles custom` | `playertitles.use` | 募捐感谢名单玩家设置/修改专属自定义称号（受 `donor.cooldown-days` 冷却限制） |
| `/titles admin` / `/titles list` / `/titles help` | `playertitles.admin`（默认 OP） | 打开管理面板 / 查看全部头衔 / 帮助 |
| `/titles give\|take\|revoke <玩家> <id>` | `playertitles.admin` | 授予 / 收回 / 撤销玩家头衔 |
| `/titles giveall <id\|all>` | `playertitles.admin` | 批量授予所有玩家头衔 |
| `/titles create\|delete\|setname\|setcolor\|setdesc\|setvisible\|setplatedname\|setplateddesc ...` | `playertitles.admin` | 创建、删除与编辑头衔及镀金变体属性 |
| `/titles donor <add\|remove\|list\|reset> ...` | `playertitles.admin` | 管理募捐感谢名单与改名冷却 |
| `/titles reload` | `playertitles.admin` | 重载配置与数据 |

## 配置要点（`plugins/PlayerTitles/config.yml`）

- `menu-item`：主城入口道具材质（默认 `NETHER_STAR`）、槽位（默认 `8`）与防覆盖补发延迟（`retry-ticks: 40`）；
- `nametag.lobby-world`：自动重刷头顶头衔的主城世界名（默认 `world`）；
- `chat.enabled` / `chat.separator`：聊天栏头衔显示开关与分隔符；
- `donor.cooldown-days`：募捐自定义称号修改冷却天数（默认 `30`，`0` 为不限）。

## 构建

```bash
# 随主构建脚本自动构建（含 PlayerTitles install）
tools/build.sh --deploy

# 单独构建
mvn -B -f PlayerTitles/pom.xml clean install -DskipTests
```
