# games-server-plugins

Paper 26.2（Java 25）小游戏服务器插件 monorepo：一套基于多世界房间与统一会话框架的主城 + 多小游戏工程，外加独立的 1.8.8 PvP 插件、Velocity 代理插件与战线模式子模块。

---

## 仓库结构

| 路径 | 说明 |
| --- | --- |
| [`服务器小游戏插件/`](服务器小游戏插件/README.md) | **Paper 26.2 主工程（49 个 Maven 模块）**：`MiniGameLib` 框架库、`HubCore` 主城中枢、`GameWorlds` 多世界托管、`MiniGameCombat` 战斗规则、40 款小游戏与常驻设施、主城工具插件（`LobbyToys`、`HubNPC`、`JoinQuitDisplay-26.2`、`DreamCore`、`DevTools`） |
| [`paper-hold-the-fort/`](paper-hold-the-fort/README.md) | **Hold the Fort（战线模式，v0.3.1）**：Gradle / Kotlin DSL 独立仓库，以 **git submodule** 引入，已接入 `MiniGameLib` 房间与会话框架 |
| [`PlayerTitles/`](PlayerTitles/README.md) | **头衔插件（v1.5.1）**：通过 Bukkit Services 暴露 `TitleProvider` |
| [`JoinQuitBroadcast/`](JoinQuitBroadcast/README.md) | 旧版 Paper 26.2 单端进退服播报（`v1.2.0`，交付服已改用 `JoinQuitDisplay-26.2`） |
| [`服务器小游戏插件/1.8pvp服插件/`](服务器小游戏插件/1.8pvp服插件/README.md) | **PaperSpigot 1.8.8 插件**：`Bridge`（战桥）、`NpcMenu`、`JoinQuitDisplay`（1.8.8 版） |
| [`velocity代理插件/`](velocity代理插件/README.md) | **Velocity 代理端插件**：`gtmctab`、`velocity-fallback`、`JoinQuitBroadcast-Velocity` |
| [`tools/`](tools/README.md) | **Linux 构建 / 自检 / 冒烟 / 交付打包工具链** |

---

## 环境要求

- **JDK 25**（Paper 26.2 最低要求）
- **Maven 3.9+**（Linux 可运行 `tools/fetch-maven.sh` 自动安装到 `.server/tools/`）
- **Python 3**（版本一致检查、事件桥接体检、假玩家冒烟等）

---

## 构建与验证

### Linux 主工作流（推荐，`tools/`）

```bash
# 首次拉取本地 Maven
tools/fetch-maven.sh

# 校验 51 个 Maven 模块的 pom.xml 与 plugin.yml 版本一致（R4）
tools/version-check.py

# 全量 clean 构建（50 个 Maven jar，跳过带 .build-skip 的 DevTools）→ .server/deploy/plugins/
tools/build.sh --deploy

# 构建守城子模块（Gradle 离线）→ .server/deploy/plugins/HoldTheFort.jar
tools/build-htf-gradle.sh

# 离线框架逻辑自检（43 项状态机/上下文/委派/契约断言）+ 事件桥接静态检查
tools/selfcheck.sh

# 无头冒烟测试 / 前台起服 / 交付打包
tools/smoke.sh --deploy --commands <命令文件>
tools/serve.sh --deploy
tools/pack-server.sh --server <已关服的服务端目录> <输出.tar.gz>
```

### 纯 Maven 构建（CI 使用）

```bash
cd 服务器小游戏插件
mvn -B -f MiniGameLib/pom.xml clean install -DskipTests
for pom in */pom.xml; do
  [ "$pom" = "MiniGameLib/pom.xml" ] && continue
  [ -f "$(dirname "$pom")/.build-skip" ] && continue
  mvn -B -q -f "$pom" clean package -DskipTests
done

mvn -B -q -f ../PlayerTitles/pom.xml clean install -DskipTests
mvn -B -q -f ../JoinQuitBroadcast/pom.xml clean package -DskipTests
```

### 1.8.8 与 Velocity 插件（不进主反应堆）

```bash
# 1.8.8 纯 javac（需指定 SPIGOT_JAR 指向 1.8.8 服务端 jar）
cd 服务器小游戏插件/1.8pvp服插件/Bridge  && python3 build.py
cd 服务器小游戏插件/1.8pvp服插件/NpcMenu && python3 build.py

# Maven 模块
mvn -B -f 服务器小游戏插件/1.8pvp服插件/JoinQuitDisplay/pom.xml package -DskipTests
mvn -B -f velocity代理插件/velocity-fallback/pom.xml package -DskipTests
mvn -B -f velocity代理插件/JoinQuitBroadcast-Velocity/pom.xml package -DskipTests
```

`gtmctab` 为纯源码编译，见 [velocity代理插件/gtmctab/README.md](velocity代理插件/gtmctab/README.md)；上游保留的 Windows `build.ps1` / `build.bat` 仍位于 `服务器小游戏插件/`。

---

## 文档导航

| 主题 | 文档 |
| --- | --- |
| 仓库级 AI / 开发协作总纲 | [AGENTS.md](AGENTS.md) |
| 框架核心不变量与当前验收进度（I1–I5 / R1–R4） | [服务器小游戏插件/docs/框架不变量.md](服务器小游戏插件/docs/框架不变量.md) |
| 当前交付服务端、回归证据与交接说明 | [服务器小游戏插件/docs/交接.md](服务器小游戏插件/docs/交接.md) |
| 战桥、传统起床战争与战斗规则 | [1.8 PvP 迁移与验收](<服务器小游戏插件/docs/1.8 PvP 迁移可行性与待办.md>) |
| 惊天矿工团和末日降临的适配顺序 | [上游适配计划](服务器小游戏插件/docs/上游适配计划.md) |
| 会话模型与派对编排（I1 / I4 / I5 / D17） | [服务器小游戏插件/docs/会话模型.md](服务器小游戏插件/docs/会话模型.md) |
| 模板、地图与多世界房间架构（D19 / D24 / D25） | [服务器小游戏插件/docs/房间与世界架构.md](服务器小游戏插件/docs/房间与世界架构.md) |
| 事件裁决与桥接设计（I3） | [服务器小游戏插件/docs/区域裁决设计.md](服务器小游戏插件/docs/区域裁决设计.md) |
| 房间等待与主持人流程（D20 / D21） | [服务器小游戏插件/docs/房间流程.md](服务器小游戏插件/docs/房间流程.md) |
| 玩家可见流程（指南针 → 选房 → 对局 → 观战 → 回城） | [服务器小游戏插件/docs/玩家可见流程.md](服务器小游戏插件/docs/玩家可见流程.md) |
| 接入新小游戏插件指南 | [服务器小游戏插件/docs/游戏插件接入指南.md](服务器小游戏插件/docs/游戏插件接入指南.md) |
| 全服唯一玩家战绩文件（`players.yml`） | [服务器小游戏插件/docs/玩家记录.md](服务器小游戏插件/docs/玩家记录.md) |
| Paper 26.2 与框架已知坑排查 | [服务器小游戏插件/docs/已知坑.md](服务器小游戏插件/docs/已知坑.md) |

---

## 不入库内容与子模块

- `.server/`（本地 Paper 服务端、交付压缩包、世界存档、Maven 缓存与冒烟日志）、各模块 `target/`、`*.jar` 均已 `.gitignore`。
- 子模块 `paper-hold-the-fort` 初始化命令：`git submodule update --init`。修改子模块须在其自身分支提交推送后再更新主仓库指针，详见 [AGENTS.md](AGENTS.md)。
