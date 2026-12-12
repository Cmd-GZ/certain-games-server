# 服务器小游戏插件（Paper 26.2 主工程）

Paper 26.2（Java 25）单服多小游戏与主城插件主工程：4 个核心框架模块 + 40 个小游戏/常驻设施模块 + 5 个主城/工具模块（共 **49 个 Maven 模块**），外加同目录下不进主反应堆的 `1.8pvp服插件/`，以及根目录下以 git submodule 引入的战线模式 `paper-hold-the-fort/`。

---

## 核心架构

```text
         ┌─────────────────────────────────────────────────┐
         │  MiniGameLib (v1.48.0)                          │
         │  GameSession · PlayerSessions · RegionEvents ·  │
         │  RoomManager · Worlds(tpl:) · PlayerStats       │
         └──────────▲──────────────────────────▲───────────┘
                    │ provided                 │ provided
         ┌──────────┴──────────┐               │
         │  HubCore (v1.37.0)  │               │   GameWorlds (v1.3.0)
         │  大厅·菜单·选房GUI  │               │   /gw 底层世界托管
         │  /hub·Tab·观战·体检 │               │   tmpl_ / room_ / 持久
         └──────────▲──────────┘               │
                    │ depend: [MiniGameLib, HubCore]
         ┌──────────┴──────────────────────────┴───────────┐
         │  34 个多世界房间小游戏 + 5 个 D26 主城常驻设施   │
         │  （全部接入 GameSession，0 @EventHandler）       │
         └─────────────────────────────────────────────────┘
```

- **依赖方向**：所有游戏与 `HubCore` 编译期 `provided` 依赖 `MiniGameLib`；运行时按各自 `plugin.yml` 声明加载顺序。改动 `MiniGameLib` 公共签名后必须全量构建部署。
- **全服玩家战绩**：唯一文件 `plugins/MiniGameLib/players.yml`（[docs/玩家记录.md](docs/玩家记录.md)）。
- **模板与地图表**：`plugins/MiniGameLib/{templates.yml,maps.yml}`（34 模板 / 57 条地图和模式，已同步在 `MiniGameLib/src/main/resources/`）。

---

## 模块清单

### 核心框架（4 个）

| 模块 | 说明 |
| --- | --- |
| [`MiniGameLib/`](MiniGameLib/README.md) | 公共框架库：会话状态机、归属链、区域裁决、多世界房间引擎、`Worlds` 令牌、战绩与诊断 |
| [`HubCore/`](HubCore/README.md) | 主城中枢：大厅、指南针菜单派生、选房 GUI、`/hub` 高层控制面、`/hub doctor`、Tab 与观战 |
| [`GameWorlds/`](GameWorlds/README.md) | 底层多世界托管（`/gw`）：持久世界加载、模板编辑（`load`/`tp`/`close`）与 gamerule 管理 |
| [`MiniGameCombat/`](MiniGameCombat/) | 实现 [1.8 战斗规则](<docs/1.8 PvP 迁移可行性与待办.md>)，由框架按游戏、地图和建房选项确定生效范围 |

### 独立 / 多图房间小游戏（14 个 + 子模块 `HoldTheFort`）

| 模块 | 游戏名 | 模块 | 游戏名 |
| --- | --- | --- | --- |
| [`ArcadeParty/`](ArcadeParty/README.md) | 街机派对（编排器） | [`BlockedCombat/`](BlockedCombat/README.md) | 惊天矿工团（可选部署） |
| [`BuildRun/`](BuildRun/README.md) | 你建我跑 | [`DontDoIt/`](DontDoIt/README.md) | 不要做挑战 |
| [`DuelArena/`](DuelArena/README.md) | 单挑 PvP（4 图） | [`FootballArena/`](FootballArena/README.md) | 绿茵足球 |
| [`GuessTheBuild/`](GuessTheBuild/README.md) | 建筑猜猜乐 | [`LuckyBedWars/`](LuckyBedWars/README.md) | 幸运起床战争 |
| [`LuckyPillar/`](LuckyPillar/README.md) | 幸运之柱 | [`MurderMystery/`](MurderMystery/README.md) | 密室杀手（4 图） |
| [`SuperNiuma/`](SuperNiuma/README.md) | 超级牛马 | [`TNTBattle/`](TNTBattle/README.md) | TNT 对战（3 图） |
| [`WarBridge/`](WarBridge/) | 战桥（原场地共用三种模式） | [`ClassicBedWars/`](ClassicBedWars/) | 传统起床战争（11 图） |

*(另：[`paper-hold-the-fort/`](../paper-hold-the-fort/README.md) 战线模式 `v0.3.1` 作为子模块独立构建，同样接入本框架。)*

### 派对子游戏（20 个，单开自动套壳 `flow: single`）

| 模块 | 游戏名 | 模块 | 游戏名 |
| --- | --- | --- | --- |
| [`AnimalSlaughter/`](AnimalSlaughter/README.md) | 动物屠宰 | [`AnvilBattle/`](AnvilBattle/README.md) | 铁砧掘战 |
| [`ArrowRain/`](ArrowRain/README.md) | 万箭齐发 | [`BombardmentZone/`](BombardmentZone/README.md) | 轰炸区 |
| [`ColorParty/`](ColorParty/README.md) | 色盲派对 | [`DeathSwap/`](DeathSwap/README.md) | 死亡交换（4 模式） |
| [`DigToBottom/`](DigToBottom/README.md) | 一掘到底 | [`FireJumper/`](FireJumper/README.md) | 跃火者 |
| [`GroupRace/`](GroupRace/README.md) | 群友竞速赛 | [`HillKing/`](HillKing/README.md) | 高台之王 |
| [`HotPotato/`](HotPotato/README.md) | 烫手山芋 | [`JumpFill/`](JumpFill/README.md) | 跳水填格 |
| [`KnockbackBattle/`](KnockbackBattle/README.md) | 击退大战 | [`LandClaim/`](LandClaim/README.md) | battlefield 1 (占地1) |
| [`MemoryFlip/`](MemoryFlip/README.md) | 记忆翻牌 | [`OneShot/`](OneShot/README.md) | One Shot |
| [`RedLight/`](RedLight/README.md) | 一二三木头人 | [`SeatGrab/`](SeatGrab/README.md) | 抢位占座 |
| [`SnakeParty/`](SnakeParty/README.md) | 蛇行派对 | [`TntRun/`](TntRun/README.md) | 雪塔大作战 |

### D26 主城常驻设施（5 个，不模板化、已接 `GameSession` + `RegionRegistry`）

- [`SkyPit/`](SkyPit/README.md)（天坑）· [`BridgePractice/`](BridgePractice/README.md)（搭路练习）· [`LiarBar/`](LiarBar/README.md)（骗子酒馆）· [`ArcheryMaster/`](ArcheryMaster/README.md)（箭术大师）· [`CloudWalk/`](CloudWalk/README.md)（云中漫步）

### 待建图 / 主城工具 / 独立模块（6 个）

- [`Quark/`](Quark/README.md)（粒子枪战，尚缺正式地图，已登记为 I3 待迁例外）
- [`LobbyToys/`](LobbyToys/README.md)（大厅玩具、座椅与哈基米钢琴，资源包见 [`LobbyToys/resourcepack/README.md`](LobbyToys/resourcepack/README.md)）
- [`HubNPC/`](HubNPC/README.md)（主城交互 NPC）· [`JoinQuitDisplay-26.2/`](JoinQuitDisplay-26.2/README.md)（Velocity 感知进退服播报）
- [`DreamCore/`](DreamCore/README.md)（独立梦核世界生成器，不随小游戏服部署）· `DevTools/`（开发一次性工具，含 `.build-skip` 永不发布）

---

## 文档与命令速查

- **AI 协作入口**：[AGENTS.md](AGENTS.md)
- **框架设计文档**：[`docs/`](docs/框架不变量.md)（`框架不变量` / `交接` / `会话模型` / `房间与世界架构` / `区域裁决设计` / `房间流程` / `玩家可见流程` / `游戏插件接入指南` / `玩家记录` / `已知坑`）
- **Linux 构建与验证**：在仓库根目录运行 `tools/build.sh --deploy`、`tools/version-check.py`、`tools/selfcheck.sh`、`tools/smoke.sh`，详见 [tools/README.md](../tools/README.md)。
- **Windows 上游脚本**：保留 `build.ps1` / `build.bat` / `verify.ps1` / `pack-upload.ps1` 等供上游 Windows 环境参考。
