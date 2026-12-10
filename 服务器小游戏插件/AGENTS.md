# AGENTS.md — Paper 26.2 主工程协作入口

> 本文件是 `服务器小游戏插件/` 的精简操作指南，配合根目录 [../AGENTS.md](../AGENTS.md) 使用。
> 修改前先按下方路由表只读相关文档，避免通读无关源码。

---

## 1. 六条协作纪律

1. **先拿证据再改代码**：先看 `/hub doctor`、日志、配置或 `javap -c` 字节码，不凭记忆猜底层行为。
2. **范围锁定**：只改用户指定模块，不顺手动其他插件或 `MiniGameLib` / `HubCore` 公共接口；需扩大范围先确认。
3. **有歧义先问**：玩法规则歧义直接问；架构改动先对齐 [docs/框架不变量.md](docs/框架不变量.md)。
4. **改完必须验证**：`tools/version-check.py` → `tools/build.sh --deploy` → `tools/selfcheck.sh` → 对应冒烟或回归，绝不留半成品构建。
5. **遵守不变量与硬规则**：
   - 游戏模块**禁止 `@EventHandler`**（I3），事件统一走 `GameSession` / `SessionArbiter` / `onGameEvent`；
   - 坐标落盘必须走 `Worlds.writeLocation` / `Worlds.writeWorld` 写 `tpl:` 令牌，**禁止把 `room_*` 写入磁盘**；
   - **禁止 `onDisable` 拿旧内存整份回写配置**（R2），显式保存前先 `reloadConfig()`；
   - `pom.xml` 与 `plugin.yml` 版本必须一致，游戏声明 `minigame.contract: 1`（R4）；
   - `gamehub:` 命名空间不可改名；YAML `键: 值` 冒号后必须有空格；`.ps1` 文件保持纯 ASCII。
6. **严禁运行时部署**：先 `stop` 停服，再部署 jar / 覆盖配置，再起服。

---

## 2. 工程速览

- **Paper `26.2-126` / Java 25**，`服务器小游戏插件/` 含 **46 个 Maven 模块**（框架 3 + 游戏/设施 38 + 工具 5，其中 `DevTools` 带 `.build-skip`），加根目录 `PlayerTitles`、`JoinQuitBroadcast` 共 **48 个 Maven 模块**（`tools/build.sh` 产出 47 个 jar），外加 Gradle 子模块 `paper-hold-the-fort`（`v0.3.1`）。
- 交付服务端共加载 **49 个插件**、注册 **37 个游戏**（32 个有地图房间游戏 + 5 个 D26 主城常驻设施 + 1 个无地图 `Quark`；`BridgePractice` 为主城常驻设施未挂菜单）、**22 模板 / 43 地图**。
- 全服玩家战绩唯一文件：`plugins/MiniGameLib/players.yml`（`com.hub.data.PlayerStats`）。
- 改动 `MiniGameLib` 公共 API 后须全量构建并部署全部插件 jar。

---

## 3. 文档路由表

| 要做的事 | 只读这个 |
| --- | --- |
| 不变量规范与审查进度（I1–I5 / R1–R4） | [docs/框架不变量.md](docs/框架不变量.md) |
| 当前交付包、回归证据与 D22 多房规范 | [docs/交接.md](docs/交接.md) |
| 会话状态机、归属链与派对编排（D17） | [docs/会话模型.md](docs/会话模型.md) |
| 模板 / 地图 / 房间引擎与 `/gw` 命名规则 | [docs/房间与世界架构.md](docs/房间与世界架构.md) |
| 事件裁决、桥接与例外表（I3） | [docs/区域裁决设计.md](docs/区域裁决设计.md) |
| 等待室倒计时与主持人流程（D20 / D21） | [docs/房间流程.md](docs/房间流程.md) |
| 玩家可见 UI、菜单、观战与回城 | [docs/玩家可见流程.md](docs/玩家可见流程.md) |
| 接入一款新小游戏 | [docs/游戏插件接入指南.md](docs/游戏插件接入指南.md) |
| 玩家战绩与备份 | [docs/玩家记录.md](docs/玩家记录.md) |
| Paper 26.2 与框架已知坑 | [docs/已知坑.md](docs/已知坑.md) |
| 修改某个具体插件 | `<插件目录>/README.md` |

---

## 4. 常用命令（仓库根目录执行）

```bash
tools/version-check.py                          # R4 版本一致性检查（48 模块）
tools/build.sh --deploy                         # 全量 clean 构建 47 个 Maven jar → .server/deploy/plugins/
tools/build-htf-gradle.sh                       # 离线构建 HoldTheFort.jar
tools/selfcheck.sh                              # 离线框架断言（132 条）+ 事件桥接检查（53/66）
tools/smoke.sh --deploy --commands <文件>       # 无头冒烟测试
tools/serve.sh --deploy                         # 前台人工联调服（echo stop > .server/.serve.fifo 关服）
tools/verify-round.sh <game> <地图名>           # 单房完整闭环验证
tools/verify-two-rooms.sh <game>                # 同图双房并发验证
tools/pack-server.sh --server <目录> <输出.tar.gz>  # 打包已关服的交付副本 + SHA-256
```

---

## 5. 汇报收尾格式

```text
改了什么：<文件列表，一句话一个>
编译：tools/build.sh --deploy（及 build-htf-gradle.sh 如涉及）
自检 / 冒烟：version-check / selfcheck / smoke 结果
服务端变化：是否有新交付包（路径 + 字节数 + SHA-256）
文档同步：已同步的 README / docs
```
