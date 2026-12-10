# AGENTS.md — games-server-plugins 仓库级约定

本文件管理整个 monorepo。Paper 26.2 主工程的精简操作手册见 [服务器小游戏插件/AGENTS.md](服务器小游戏插件/AGENTS.md)。

---

## 1. 当前状态与分支交付（2026-12-11 基线）

| 项 | 值 |
| --- | --- |
| 工作分支 | **`origin/restruction`**（不是 `main`） |
| 上游远端 | `upstream` = `https://github.com/Breeze-dust/games-server-plugins.git`（三条选定分支已并入 `restruction`） |
| 自身远端 | `origin` = `git@github.com:Cmd-GZ/certain-games-server.git` |
| 推送注意 | 若默认 `ssh` 受 `/etc/ssh/ssh_config.d/` 权限影响，使用：<br>`GIT_SSH_COMMAND="ssh -F /dev/null -o StrictHostKeyChecking=no" git push` |
| 重构状态 | **框架重构、异步按地图建房与 MCA/MCC 裁切收尾已完成**：48 个 Maven 模块版本 0 差异，47 个 Maven jar（`MiniGameLib 1.47.0` / `HubCore 1.36.0`）+ `HoldTheFort 0.3.1` 全量构建通过；离线自检 **132/132** + 事件桥接 **53/66**；交付服加载 **49 个插件**、**37/37 契约一致**、**22 模板 / 43 地图**（已同步回仓库资源，默认 `copy.mode: mca`）、**0 目录漂移**、**0 区域重叠**、**全部 36 个活跃游戏/设施 0 `@EventHandler`** |
| 最新交付包（本机） | `.server/release-20261211-perf/minigame-20261211-restruction-perf-1.47.0.tar.gz`（详见 [交接.md](服务器小游戏插件/docs/交接.md)） |

---

## 2. 验收基线：五条不变量 + 四条硬规则

唯一权威基线为 [服务器小游戏插件/docs/框架不变量.md](服务器小游戏插件/docs/框架不变量.md)，任何改动不得违反：

| # | 条目 | 一句话要求 |
| --- | --- | --- |
| **I1** | 玩家归属是一条链 | 不能同时属于两个并列对局；允许嵌套（派对 ⊃ 当前小游戏）；已在 A 局加入 B 局一律拒绝（D23） |
| **I2** | 区域归属单射 | 一块世界/AABB 同时只归一个对局或常驻设施；未认领的是公共区 |
| **I3** | 事件裁决唯一 | 一条事件只有一个裁决者；**游戏模块禁止出现 `@EventHandler`**（除已登记例外 `ArcadeParty` / `Quark`） |
| **I4** | 生命周期唯一出口 | 对局只能由幂等的 `GameSession#end(EndReason)` 结束，并递归传播、销毁所属房间（D25） |
| **I5** | 状态转移封闭 | 状态仅按 `SessionState` 转移表变化，非法转移抛异常 |
| **R1** | 单一事实源 | 游戏定义唯一来自 `plugin.yml` 的 `minigame.key`，菜单 / 观战 / tab / 目录全部派生 |
| **R2** | 单一写者 | 每份持久化数据只有一个写入者；**禁止 `onDisable` 拿旧内存整份回写配置** |
| **R3** | 失败可见 | 禁止 `catch (Exception ignored)`；被捕获异常记入 `Failures`，`/hub doctor` 可查 |
| **R4** | 契约一致 | `pom.xml` 版本 == `plugin.yml` 版本（`tools/version-check.py` 强制），且声明 `minigame.contract: 1` |

---

## 3. 文档路由表（按需只读一份）

| 想知道什么 | 读这里 |
| --- | --- |
| 不变量定义与当前审查进度 | [服务器小游戏插件/docs/框架不变量.md](服务器小游戏插件/docs/框架不变量.md) |
| 交付服务端现状、验证证据、D22 改造规范与待联调项 | [服务器小游戏插件/docs/交接.md](服务器小游戏插件/docs/交接.md) |
| 会话模型（`GameSession` / `PlayerSessions`）与派对编排（D17） | [服务器小游戏插件/docs/会话模型.md](服务器小游戏插件/docs/会话模型.md) |
| 模板 / 地图 / 多世界房间引擎与三段世界命名（D19 / D24 / D25） | [服务器小游戏插件/docs/房间与世界架构.md](服务器小游戏插件/docs/房间与世界架构.md) |
| 事件分发、区域裁决、`check-event-bridge.py` 与例外表（I3） | [服务器小游戏插件/docs/区域裁决设计.md](服务器小游戏插件/docs/区域裁决设计.md) |
| 等待室倒计时与主持人流程（D20 / D21） | [服务器小游戏插件/docs/房间流程.md](服务器小游戏插件/docs/房间流程.md) |
| 玩家可见流程（指南针 → 菜单 → 选房 → 对局 → 观战 → 回城） | [服务器小游戏插件/docs/玩家可见流程.md](服务器小游戏插件/docs/玩家可见流程.md) |
| 接入新小游戏插件 | [服务器小游戏插件/docs/游戏插件接入指南.md](服务器小游戏插件/docs/游戏插件接入指南.md) |
| 全服唯一玩家记录 `players.yml` | [服务器小游戏插件/docs/玩家记录.md](服务器小游戏插件/docs/玩家记录.md) |
| Paper 26.2 与框架已知坑 | [服务器小游戏插件/docs/已知坑.md](服务器小游戏插件/docs/已知坑.md) |
| Linux 工具脚本用法 | [tools/README.md](tools/README.md) |

---

## 4. 十条工程硬规则

1. **`tools/build.sh` 必须 `clean`**：增量构建残留的半成品 `target/classes` 会导致启动报 `Unresolved compilation problems`。
2. **`smoke.sh` 错误正则**：Paper 日志格式为 `[HH:MM:SS ERROR]:`，断言正则必须是 ` (ERROR|SEVERE)\]:`。
3. **复制世界必须 `--reflink=auto`**：绝不能用 `always`（开发机 btrfs，生产机 ext4 会直接失败）。
4. **复制世界后必须清理三项身份文件**：`<房间>/data/paper/metadata.dat`、`session.lock`、`level.dat_old`。
5. **测试临时改动测完必须还原**：还原基准是交付副本（`.server/run/small_games/20261205`），不要污染交付配置；有意的交付配置改动须记入 [交接.md](服务器小游戏插件/docs/交接.md)。
6. **用户说"检查/看看"时只读不改**：先给结论，等确认再动手。
7. **动玩家可见功能前先读 [玩家可见流程.md](服务器小游戏插件/docs/玩家可见流程.md)**：避免遗漏指南针、等待室道具、选房 GUI、Tab、观战或头衔联动。
8. **严禁在服务端运行时 `--deploy`**：热替换已加载 jar 会触发 `NoClassDefFoundError`（先 `stop` 再部署）。
9. **会话生命周期必须成对**：`join` 先挂会话再入队（D23），退出/结束必摘干净；冒烟必须覆盖"退出 A 游戏后再进 B 游戏"。
10. **不确定底层机制直接读字节码（`javap -c`）**：不凭 javadoc 或记忆下结论。

---

## 5. 已拍板的核心架构决策（D1–D26 摘要，无需重复询问）

- **世界与模板**：主城不模板化（D1）；模板目录不提前裁剪瘦身（D3）；暂不用 tmpfs（D4）；房间与对局 1:1，对局结束即销毁，不做复用池（D11 / D25）；若将来预热仅做小规模按热度懒预热 4–8 槽（D12 / D14）；扩大常驻世界前先将 JVM 堆调至 `-Xms4G -Xmx6G`（D13）；世界三段命名 `tmpl_` / `room_` / 无前缀持久世界（D19）。
- **配额与 UI**：单游戏上限暂定 8 房（D2）、全服不限 `max-rooms: 0`（D9）；选房 UI 第 0 格永远「创建新房间」、后 8 格有房才显示（D10）。
- **会话与编排**：单局小游戏统一协议不统一流程（D5）；`end()` 幂等忽略重复调用（D6）；玩家跨局加入一律拒绝且不刷 `Failures`（D7 / D23）；派对同样房间化，是房间的编排属性 `flow: party|single`（D15 / D17）；所有小游戏统一按多房间键（`roomId`）建模（D22）；`/hub` 为高层语义控制面、`/gw` 为底层原子命令（D24）。
- **特殊形态与上游口径**：常驻公共设施（`SkyPit`、`BridgePractice`、`LiarBar`、`ArcheryMaster`、`CloudWalk`）不模板化、不房间化，但必须接入 `GameSession` 与 `RegionRegistry`（D26）；`HoldTheFort` 直接依赖 `MiniGameLib`、`HubBridge` 退役（D16）；验收标准是上游的玩法与功能机制，而非照搬上游代码结构（D18）；等待流程同时支持上游 30s/OP 暂停（D20）与主持人 300s 模式（D21）。

---

## 6. 环境事实速查

- **JDK / Paper**：JDK 25（`/usr/lib/jvm/java-25-openjdk`），Paper `26.2-126`，世界位于 Moonrise 目录 `world/dimensions/minecraft/<名>/`。
- **生产机**：ext4 文件系统、32GB 物理内存（启动脚本默认 `-Xmx2G` 会卡死堆空间，上生产建议 `-Xms4G -Xmx6G`）。
- **启动告警预期**：各房间化游戏配置均采用 `tpl:<模板>` 令牌，开服尚未建房时提示"场地未配置完整"属正常行为。
- **离线假玩家冒烟**：无外网环境下 `SkinsRestorer` 同步查 Mojang 易触发 30s `slow_login`，隔离冒烟副本临时移出该插件即可（交付副本保留）。

---

## 7. 子仓库（`paper-hold-the-fort`）改动规矩

`paper-hold-the-fort/` 是独立 git submodule（当前指向 `25d848d`，`v0.3.1`）：

1. 禁止直接在子仓库的 `master` / `main` 上修改，改动前先拉取并自建分支；
2. 子仓库改动必须先提交并推送到它自己的远端，再回主仓库提交 submodule 指针更新；
3. 主仓库的 `tools/build-htf-gradle.sh` 用于离线构建 `HoldTheFort.jar`；正式环境也可在子目录直接跑 `./gradlew clean build`。
