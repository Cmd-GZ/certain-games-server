# DreamCore（梦核探索世界）

> 速查卡（AI 先读这里，别先读源码）

- **一句话职责**：自己创建并托管一个梦核风格的探索世界 `world_dream`（自定义区块生成器），**不依赖** MiniGameLib / HubCore / GameWorlds。
- **入口**：`DreamCore/src/main/java/com/dreamcore/DreamCorePlugin.java#onEnable`。顺序：`saveDefaultConfig()` → 按配置构造 `DreamChunkGenerator(seed, half)` → 世界里没有 `world_dream` 就用 `WorldCreator` 创建（自定义生成器 + `DreamBiomeProvider`，生物群系统一 `CHERRY_GROVE`，自带花瓣粒子）→ `applyRules()` 套世界规则和边界 → 注册虚空救援 → 注册 `/dream`。
- **世界内容**（64×64 一格的“地块”，按坐标哈希决定）：
  - `PLAZA`：奶白瓷砖广场、路灯、长椅、樱花树、花瓣/草；约 45% 放一个巨型童年物件（巨椅 / 泰迪熊 / 雪花屏电视 / 巨型门 / 秋千 / 红蘑菇）。
  - `POOL`：蓝白瓷砖、下沉泳池（部分有水、部分干涸）、跳台、泳池小屋、躺椅遮阳伞。
  - `INTERIOR`：巨室或长廊——8 格高墙、巨型门洞、地毯、吸顶灯、柱子、桌椅、自动售货机。
  - `CLOUD`：整块虚空 + 十字形 3×3 云瓦垫脚路（四条臂都停在边长中点，相邻云岛和平地会自动接上）+ 飘浮岛（樱花树/巨型门/长椅、藤蔓、瀑布）+ 下方云海。
  - 全图边缘有一圈高低起伏的云墙，遮住世界边界；掉进虚空会传送回出生点并提示「你从梦里醒来。」。
  - 出生点 `(0, 65, 8)`：圆形白瓷砖平台、粉色地毯、发光巨型拱门、四盏路灯。
- **命令**：`/dream`（无参 = info）、`/dream info`、`/dream tp`、`/dream pregen [半宽区块]`、`/dream stop`。
  - `pregen` 从区块 `(-half,-half)` 生成到 `(half-1,half-1)`；默认 = 配置里的满边界。已存在的区块会跳过（但仍会读入预览图）。
  - 结束时会 `world.save()`，并把俯视预览写到 `plugins/DreamCore/preview.png`。
- **权限**：`dreamcore.use`（默认 true，info/tp）、`dreamcore.admin`（默认 OP，pregen/stop）。
- **配置**（`DreamCore/src/main/resources/config.yml` 是模板；线上是 `server/plugins/DreamCore/config.yml`）：
  - `world-name`（默认 `world_dream`）、`seed`（默认 `20261201`）
  - `border-size`：边界边长（格），必须是 32 的倍数；**320 = 20×20 区块，1600 = 100×100 区块**。只在首次创建世界时决定生成范围/边缘云墙；改大后旧边缘云墙会留在原地。
  - `fixed-time`：固定时间（6000 = 白天）
  - `pregen-chunks-per-tick`：预生成每 tick 处理区块数（默认 3）
- **世界规则**（每次启动重新套用，写在代码里）：固定时间、关闭昼夜/天气、关闭刷怪/火焰蔓延/生物破坏、`randomTickSpeed 0`、死亡不掉落、无摔落伤害、PEACEFUL、晴天、边界伤害 0。
- **存档位置**：`server/world/dimensions/minecraft/world_dream/`（与其他 `world_xxx` 同级）。上传时整个文件夹放到服务器同一路径；`world_dream` 需要 DreamCore 插件存在才能继续向外生成，已生成范围内不装插件也能读。
- **验证方法**：
  - 启动日志出现 `DreamCore 已启用。世界=world_dream，边界=320 格（20x20 区块）`。
  - 游戏里 `/dream tp` 落在出生平台，抬头能看到发光拱门；四周每 64 格切换广场 / 泳池 / 巨室 / 云岛。
  - `/dream pregen 10` 结束后日志出现 `[DreamCore] pregen done chunks=400 ...`，`plugins/DreamCore/preview.png` 可看整张俯视图。
- **已知 / 注意**：
  - 出生点以外的区块会随玩家探索按需生成；要“完整地图”就 `pregen` 一遍。
  - 世界边界之外的区块不会生成；玩家会被边界挡住（边界伤害为 0，不会掉血）。
  - 边缘云墙由 `border-size` 决定；先小后大时旧云墙不会消失，需重建世界或接受它作为内部云带。
- **单人（single-player）使用**：`world/dimensions/minecraft/world_dream` 是服务器主世界下的
  **维度目录，没有 `level.dat`**，直接丢进 `.minecraft/saves` 不会出现在世界列表里；单机也不会加载
  Bukkit 插件。要单机玩，需要先转成独立存档：
  1. 用同版本 Paper 以 `level-name=<名字>`、`level-type=flat`、
     `generator-settings={"layers":[{"block":"minecraft:air","height":1}]}` 建一个空岛超平坦世界；
  2. 停服后把它 `dimensions/minecraft/overworld/region/*.mca` 换成 `world_dream/region/*.mca`
     （26.2 新版结构；同时复制一份到存档根 `region/` 可兼容旧结构）；
  3. 把 `level.dat` 里的世界边界设成 320、出生点 `0,65,8`（用 `/worldborder`、`/setworldspawn` 后存档）；
  4. 客户端版本必须与服务端相同（26.2 / MC 1.21.11），否则数据版本对不上。
