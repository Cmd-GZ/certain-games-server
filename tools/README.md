# tools/ —— Linux 构建、测试与交付工具链

> 本目录全部为 **Linux 可用**脚本，用于 `restruction` 分支的日常构建、冒烟回归、静态体检与服务端打包交付。
> 仓库同时保留上游原有的 Windows `.ps1`/`.bat` 脚本，两者并存互不干扰。

---

## 脚本总览

### 构建与打包

| 脚本 | 用途 | 写入范围 |
| --- | --- | --- |
| `fetch-maven.sh` | 下载安装 Apache Maven 到 `.server/tools/`（不污染系统） | `.server/tools/` |
| `build.sh` | JDK 25 + Maven 全量 `clean` 构建 **51 个 Maven jar**（`服务器小游戏插件/` 49 个含 `MiniGameLib`，跳 `.build-skip` 的 `DevTools`，加 `PlayerTitles` 与 `JoinQuitBroadcast`），并同步 vendor 副本到 `服务器小游戏插件/libs/m2/` | 各模块 `target/`、`libs/m2/`；`--deploy` 写 `.server/deploy/plugins/`；`--smoke` 连跑冒烟 |
| `build-htf-gradle.sh` | 用子模块指定的 Gradle 版本离线构建战线模式。完整缓存执行 `clean build`，只有编译依赖时提示仅打包 | `.server/htf-gradle-user/`、`.server/deploy/plugins/HoldTheFort.jar` |
| `pack-server.sh` | 打包已关服的交付副本（保留配置、快照与模板，自动排除 `session.lock`、`logs/`、`cache/`、`room_*`、`plugins-pending/`、`plugins-disabled/` 等）并生成 `.sha256` | 目标 `.tar.gz` 与 `.sha256` |
| `maven-settings.xml` | 可选 Maven 配置（本地仓库指向 `.server/m2repo`） | 只读 |

### 静态检查与离线自检

| 脚本 | 用途 | 写入范围 |
| --- | --- | --- |
| `version-check.py` | 强制校验全仓库 **52 个 Maven 模块**的 `pom.xml` 与 `plugin.yml` 版本一致（R4）；支持 `--fix` | 只读（`--fix` 改 `pom.xml`） |
| `selfcheck.sh` | 离线检查框架状态、会话、房间、契约、战斗计算、传统起床计时、惊天矿工团场地和末日降临规则，随后运行 `test_smoke.py` 和 `check-event-bridge.py` | 临时编译目录 |
| `check-event-bridge.py` | 静态审计全部游戏会话处理的事件类型是否均已被 `MiniGameLib` 桥接派发（I3） | 只读 |
| `region-report.py` | 静态扫描插件 `config.yml` 中的区域定义并输出重叠报告（需要 PyYAML） | 仅输出指定报告文件 |

### 起服、冒烟与多房回归

| 脚本 | 用途 | 写入范围 |
| --- | --- | --- |
| `serve.sh` | 前台人工测试服：支持 `--deploy`、`--fresh`、`--memory`、`--server DIR`；Ctrl-C 或 `echo stop > .server/.serve.fifo` 优雅关服 | `.server/.serve.fifo`；`--deploy` 覆盖 `plugins/*.jar` |
| `smoke.sh` | 无头冒烟测试：起服 → 等待 `Done (` → 驱动假玩家与 `--commands` → 断言插件加载数、0 行 ` (ERROR\|SEVERE)]:` 及 `--expect`/`--reject` → 干净关服 | `.server/smoke.log`；`--deploy` 覆盖 `plugins/*.jar` |
| `smoke-tntbattle.sh <隔离服目录>` | 用两个非 OP 客户端验证等待及倒计时免伤、普通 TNT、正式近战和转场。只在带交付地图的回环离线副本运行 | 隔离服与客户端日志 |
| `smoke-pvp.sh` | 在[准备好的隔离副本](<../服务器小游戏插件/docs/1.8 PvP 迁移可行性与待办.md>)上四人交叉测试传统起床、战桥和单挑的战斗规则、限时命中诊断与属性恢复 | 隔离服与本地测试日志 |
| `smoke-knockback.sh` | 使用同样的回环隔离副本，四人复测击退镐、风弹与咸鱼。检查换房前发出的风弹仍能命中原局，并从客户端收到的速度和冷却验证效果。需要交付服的街机配置及地图 | 隔离服与本地测试日志 |
| `server-guard.py` | 两个启动脚本共用的停服检查。运行 `python3 tools/server-guard.py <副本目录>` 可单独检查，非零退出时请查明原因再部署 | 检查模式不部署插件 |
| `smoke-mainline.sh <隔离服目录>` | 四人同图双开记忆翻牌，验证原有牌墙复用、收场和街机 17 选 16。须使用带交付配置的回环离线副本 | 隔离服与本地测试日志 |
| `smoke-skypit.sh <Paper 目录>` | 在新平坦世界复测天坑榜单首次到场、删除后补建且不重复、重生物品、断线回城和跨游戏归属 | 临时副本和本地测试日志 |
| `smoke-lab.py <试玩服目录>` | 从停服的[本机试玩服](../服务器小游戏插件/docs/上游适配计划.md)临时复制，复测末日降临同图双房、四人转场及矿工团两种模式。`--disaster`、`--solo`、`--team` 传地图键 | 临时副本和 `.server/smoke-lab*.log` |
| `fakeclient.py` | Paper 26.2（协议 `776`）离线假玩家客户端。支持多人同步、定时命令、切槽 `@slot=N`、`@reconnect`、`@move`、`@use`、`@place`、`@break`。`@loaded` 通知服务端场景已加载，`@hit=名字` 仅向同组其他假玩家发送近战请求，`@combat` 开始记录自身速度、血量和物品冷却 | 无落盘 |
| `verify-round.sh` | 在隔离副本 `.server/run_alt`（25561 端口）跑单游戏完整闭环：建房 → 进房 → `[RUNNING]` → 收场回收 → 0 ERROR | `.server/run_alt/` |
| `verify-two-rooms.sh` | D22 同图双房并发回归：两房同时 `[RUNNING]` → 各自 `ROUND_END` 回收 → 0 ERROR | `.server/run_alt/` |
| `verify-spectate.sh` | 校验"加入进行中房间自动切入观战"流程 | `.server/run_alt/` |
| `mcsm.sh` | 本地 MCSManager 面板辅助（daemon 24444 / web 23333 / status / instance） | `.server/mcsm/` |

冒烟时，`SMOKE_LOG` 指定服务端日志，`SMOKE_FAKE_LOG` 指定假玩家日志。两套四人脚本默认在服务端日志旁写入 `*-client.log`。多份副本并行时请使用各自的端口和日志路径。假玩家遇到意外掉线、关服前动作未完成或服务端异常退出都会使测试失败。

### 重构辅助工具（一次性迁移脚本）

| 脚本 | 用途 |
| --- | --- |
| `import-warbridge.py`、`import-classic-bedwars.py` | 向停服副本导入战桥和传统起床模板，可选导入原 UUID 记录。两者共用 `legacy_regions.py` 核对区块，详见[导入步骤](<../服务器小游戏插件/docs/1.8 PvP 迁移可行性与待办.md>)。 |
| `migrate-listener.py` | 将旧游戏 `Listener` 的 `@EventHandler` 方法迁移进 `<X>Session#onGameEvent` |
| `fix-imports.py` | 迁移后循环捕获编译缺失符号并自动补 `import` |
| `state-extract-report.py` | 扫描游戏 `Manager` 的可变字段，输出 D22 状态抽取侦察报告 |
| `smoke-arcade-party.txt` | 派对冒烟示例控制台命令表 |

---

## 常用工作流

```bash
# 1. 首次准备工具链
tools/fetch-maven.sh

# 2. 日常修改 → 校验版本 → 全量 clean 构建 → 离线自检
tools/version-check.py
tools/build.sh --deploy
tools/selfcheck.sh

# 3. 如有改动战线子模块。首次联网准备缓存可先执行下一行
# (cd paper-hold-the-fort && GRADLE_USER_HOME="$PWD/../.server/htf-gradle-user" ./gradlew clean build)
tools/build-htf-gradle.sh

# 4. 起服冒烟或人工进服联调
tools/smoke.sh --deploy --commands .server/smoke-commands.txt
tools/serve.sh --deploy

# 5. 单局 / 双房回归
tools/verify-round.sh hillking hillking_mini_game
tools/verify-two-rooms.sh hillking 2 420

# 6. 交付打包（先确保服务端已停服）
tools/pack-server.sh --server .server/run/small_games/20261205 dist/small-games.tar.gz
```

---

## 注意事项

1. **禁止在服务端运行时使用 `--deploy`**。热覆盖已加载 jar 会触发 `NoClassDefFoundError`。`serve.sh` 与 `smoke.sh` 用目录锁防止重复启动同一副本，部署期间用与 Paper 兼容的 POSIX 文件锁持有 `session.lock`。Linux 的普通 `flock` 不能单独判断 Paper 是否占用了世界。
2. **`build.sh` 必须保留 `clean`**：增量编译残留的半成品 `target/classes` 会导致启动报 `Unresolved compilation problems`。
3. **`smoke.sh` 的 ERROR 匹配正则**：Paper 日志格式为 `[06:09:08 ERROR]:`，必须使用 ` (ERROR|SEVERE)\]:`。
4. **必须优雅 `stop` 关服**：切勿直接 `kill -9`，以免存档损坏或配置状态异常。
5. **`.server/` 全目录已加入 `.gitignore`**，所有本地服务端副本、日志与构建缓存均不入库。
