# LobbyToys（主城小玩具）—— 速查卡

> AI 先读这一段，别先读源码。

- **一句话职责**：主城专用的「小玩具」系统。右键玩具道具 → 生成一个**用你自己皮肤的人形分身**（26.2 原生 `Mannequin` 实体），
  分身跟着你移动、原地自转、整体缩放弹跳；你的本体被隐身藏起来，**你的镜头/朝向完全不动**。
  默认 `hide-from-owner: false`，所以你在第三人称（F5）也能看到自己的分身；其他玩家同样看得到。
  再右键一次收回。主菜单里点「小玩具」可打开切换菜单（目前有 **分身玩具** 与 **缩小药水** 两种）。
- **缩小药水**：右键把自己的 `Attribute.SCALE` 设成 `shrink-scale`（默认 0.5），**模型和碰撞箱一起缩小**；
  再右键、离开主城、进入小游戏、死亡、下线、关服都会自动恢复原大小。分身也会跟着你一起缩小。
  **云间漫步例外**：它是主城活动（隐藏头衔需要在跑酷中使用缩小药水），`isPlaying` 不把它当成“游戏中”，
  跑酷中仍会补发小玩具、缩小药水可以正常使用。
- **椅子（登记制）**：**不是所有楼梯都能坐**，由管理员逐把登记：执行 `/lobbytoys chair` 拿到「椅子设置工具」（烈焰棒），
  右键方块 = 登记 / 取消登记（存 `plugins/LobbyToys/chairs.yml`，**这是服务器数据，上传时不要覆盖**；
  登记时面朝的方向就是坐下后的朝向）。玩家**空手右键登记的方块**坐下，坐着时空手**再右键**或按 `Shift` 起身；
  受伤、被传送、换世界、死亡、椅子被拆、下线也会自动起身。
  做法与「骗子酒馆」（LiarBar）一致：座位是隐形 marker 盔甲架（`lobbytoys-seat` 标签、不写盘），
  坐在方块上方 `seat-height`（默认 `0.45`）处，起身直接下车，不会卡进方块里。
  配置段 `chairs`：`enabled`、`seat-height`、`message`（动作栏提示，可留空）。
  实现：`ChairRegistry`（登记读/写 `chairs.yml`）+ `ChairManager`（工具道具、坐/起身/清理残留）+ `ChairListener`（右键、Shift、下坐骑、换世界、死亡、拆方块）。
- **钢琴（登记制）**：在**登记的楼梯**上弹音符盒。管理员对准楼梯执行 `/lobbytoys piano`：
  这一格会同时登记成椅子 + 钢琴（再执行一次取消钢琴，椅子保留；只认 `*_STAIRS` 方块，存 `plugins/LobbyToys/pianos.yml`，**上传时不要覆盖**）。
  玩家空手右键坐下后：
  - **背包整理**：收走主城「小游戏菜单」和玩具，**第 9 格换成「钢琴菜单」**；
    按 `Shift` 起身时关闭菜单，并把菜单/玩具/第 9 格原物品放回原槽位。
  - **1-8 = C4 Do ... C5 Do**（默认 C4 起，第 8 键是高八度的 Do）；**按完一个音会强制切到第 9 格**，
    第 9 格是复位槽（此时是钢琴菜单，不发声）：这样下一次按同一个数字键仍然算“指针变化”，可以连按。
  - **按住 A = 降一个八度，按住 D = 升一个八度**（松开立即回当前音色的基准八度：
    普通音色 C4，范围 C3–C5；哈基米 C5，范围 C4–C6）；
    **按住 W = 整体升一个半音，按住 S = 整体降一个半音**（松开立即回原音高，不会持续累加；同时按 = 0）。
  - **右键第 9 格的「钢琴菜单」= 打开 GUI**：上两行是 18 种音色，一键切换；
    中间两行是 **12 个根音（C/C#/Db/D…B）× 大调/小调**，点击后改变整架琴的音阶（小调为自然小调）。
    点完音色或调式后 GUI 会自动关闭，直接按 1-8 即可弹；空手/非菜单物品右键琴键仍可循环切换音色。
  - **Shift 起身**。音色按钢琴方块保存（所有坐这架琴的人共用）；调式按玩家保存；八度和半音不持久化。
  「哈基米」启用**马尔科夫歌词模式**：每弹一个音，用一阶字符马尔科夫链从
  **哈/基/米/摸/南/北/绿/豆/阿/西/噶/呀/库/那/路** 15 个音节里抽下一个，播放对应采样；
  转移表在插件 jar 的 `hachimi-markov.json`，采样在 `LobbyToys/resourcepack/LobbyToys-Hachimi.zip`。
  1.11.2 起每个音节预渲染了 **MIDI 47–96 的每个半音（15×50=750 个 OGG）**，
  每个采样统一 **0.30 秒**、先选稳定发声段并去首尾静音；
  用 Rubber Band **R3 精细引擎 + 保共振峰**、48kHz、OGG q6，客户端播放时 `pitch=1.0`；
  哈基米默认八度为 **C5**（A/D 可在 C4–C6 移动），普通音色仍是 C4（C3–C5）。
  资源包约 **5.4MB**；排在钢琴后面，默认钢琴右键一次即可切到。
  线上已配置 `require-resource-pack=true`，进服会强制下载；
  如果把该开关改成 `false`，没装资源包的玩家才会只静音哈基米音节，其他原版音色仍正常。
  发声点在琴键上方，附近玩家都能听到（`piano.volume` 控制）。
  实现：`PianoMenu`（GUI/背包整理）+ `HachimiLyrics`（马尔科夫链）+ `PianoRegistry`（`pianos.yml` 读写）
  + `PianoManager`（音阶/八度/半音修饰/调式/音色/发声/复位槽）+ `PianoListener`（快捷栏 + `PlayerInputEvent`）；
  右键琴键在 `ChairListener` 里处理。
  **连按的实现**：Paper 的 `handleSetCarriedItem` 是“先发 `PlayerItemHeldEvent`、事件返回后才 `setSelectedSlot(按下的键)`”，
  所以在事件里直接 `setHeldItemSlot(9)` 会被覆盖。正确做法是**取消这个事件**：服务端的取消分支会把当前槽位（第 9 格）同步回客户端，
  不再执行 `setSelectedSlot`，于是下一次按同一个键仍是指针变化。
  **注意**：
  - 坐在钢琴上右键琴键（手里不是钢琴菜单时）是“换音色”，不会像普通椅子那样起身；
    右键第 9 格钢琴菜单则是打开 GUI；起身统一按 `Shift`。
  - 第 9 格是钢琴菜单，`ToyListener` 在坐椅/骑乘时不再补发玩具，避免把菜单顶掉。
  - 1-8 不再兼作八度键；八度改用 A/D，半音修饰改用 W/S。
  - 钢琴菜单物品不能丢、不能换手、不能从第 9 格挪走。
- **坐到别人头顶**：主城里**空手右键另一个玩家**就骑到对方头顶（只认玩家，NPC / 分身 / 其他实体都不行；
  手里拿着东西右键不会上人）。被坐的人按 `Shift` 让头顶上的一串人全部下来；被坐的人**空手右键**
  方块 / 空气 / 头顶上的人 / 其他实体，会把头顶上的一串人一起甩飞（不需要长按，也不用手动对着地面）。
  被坐的人也可以再坐到别人头顶，叠成一串；A 骑 B 时 B 不能再骑 A（防成环）。
  原版空手右键空气客户端不发 use 包（SPIGOT-604）：头顶有人且主手为空时，会在准星前方挂一个**隐形 Interaction 实体**
  兜底（只对本人可见，准星前方有方块/实体时自动缩成 0），右键命中它同样会甩飞；空手时左键也会触发（挥手包兜底）。
  **座位高度**：座位是挂在被坐玩家身上的隐形小盔甲架（原版乘客链：被坐玩家 → 座位 → 乘客），
  位置由原版 `rideTick` 同步，不用逐刻传送，**跳跃不抖**；`head-sit.height`（默认 0.7）就是座位面相对对方头顶的高度，
  低于 0.5 时坐着的人的碰撞箱会压住对方的视线与右键交互。坐上去的乘客还会设为不可推动并加入
  计分板队伍 `lobbytoys_head`（`COLLISION_RULE = NEVER`）避免互相挤压。
  被坐的人或坐着的人进入**天坑 / 云中漫步 / 其他小游戏场地**、或离开 `worlds` 里的世界时自动下来；
  `keep-games`（默认 `骗子酒馆`）里的游戏不自动下来。坐上/下来都没有音效提醒。
  实现：`HeadSitManager`（乘客链座位、隐形点击体、每刻检查游戏状态）+ `HeadSitListener`（右键玩家/方块/空气、挥手、Shift、下坐骑、上下线/死亡/换世界）。
  配置段 `head-sit`：`enabled`、`max-distance`、`height`、`throw-power`、`throw-up`、`keep-games`、`messages`。
- **刮刮乐（实验功能，不在菜单里）**：`/lobbytoys scratch [行 列]` 在玩家面前生成一个**固定的 item frame**，
  里面是一张 128×128 的地图：上层是灰色涂层，下层是 `行 × 列` 的奖品格子。**按住左键**在卡面上刮，
  涂层按笔刷半径被擦掉；某格被刮掉 `reveal-threshold` 比例后算揭开，立刻发该格奖品并触发事件效果。
  再执行 `/lobbytoys scratch close`、离开 6 格、下线、换世界或超时都会自动收回。
  权限 `lobbytoys.scratch`（**默认 true，所有玩家可用**）；**故意不加入「小玩具」菜单和 HubCore 主菜单，所以菜单里看不到入口，玩家需要自己敲命令**。
  - 配置段 `scratch`：`rows` / `columns`（1-6，**默认行列就在这里改**）、`brush-radius`、`reveal-threshold`、
    `session-seconds`、`screen-distance`、`max-distance`、`max-sessions`、`hide-from-others`、
    `close-when-complete`、`close-delay-seconds`，以及 `prizes.<id>`。
  - 所有格子都刮开后默认 **5 秒**自动收回（`close-when-complete: true` + `close-delay-seconds: 5`）；
    把 `close-when-complete` 设成 `false` 就只等 `session-seconds` 超时收回。
  - 刮除手感靠 `brush-radius`（默认 6，越大越好刮）和 `reveal-threshold`（默认 0.55，越小越容易揭开）调；
    3×3 的卡用默认值大约两三次扫过就能揭开一格。
  - `hide-from-others: true`（默认）时只有本人看得到卡面，其他玩家被 `hideEntity`；改成 `false` 则附近玩家都能看到
    （适合活动围观，但别人也能看到你刮开的进度）。
  - 每个奖品可配 `name` / `material` / `amount` / `weight` / `color`（#RRGGBB）/ `label`（卡面 ASCII 文字）/
    `sound` / `message` / `image`（`plugins/LobbyToys/scratch-images/` 下的 PNG）/ `commands`。
  - **事件效果**：`commands` 会以控制台身份执行，支持 `%player%` / `%uuid%` / `%prize%`；
    每次揭开还会触发自定义事件 `ScratchCardPrizeEvent`（`com.lobbytoys.scratch`），其他插件可直接监听。
  - 屏幕只对本人可见（其他玩家被 `hideEntity`，可用 `scratch.hide-from-others: false` 改成所有人可见），
    地图 id 按 `max-sessions` 建池复用，不会无限增长。
  - 地图像素字体只认 ASCII，所以 `label` 里的中文会被过滤；中文奖品名仍会显示在聊天/动作栏里。
- **入口**：`LobbyToys/src/main/java/com/lobbytoys/LobbyToysPlugin.java#onEnable`
  （`saveDefaultConfig` → `Settings` + `ToyRegistry` → `CloneManager` 每刻 tick 任务 → 注册 `ToyListener` + `ToyMenu` →
  `/lobbytoys` 命令 → 每 100 刻 `ToyListener#refillAll` 给主城玩家补道具）。
- **命令**：`/lobbytoys menu`、`/lobbytoys give [玩家]`、`/lobbytoys off`、`/lobbytoys chair`、`/lobbytoys piano`、
  `/lobbytoys scratch [行 列|close]`、`/lobbytoys debug`、`/lobbytoys reload`、`/lobbytoys help`；
  别名 `toys` / `toy`。权限 `lobbytoys.use`（默认 true）、`lobbytoys.admin`（默认 op）、`lobbytoys.scratch`（默认 true）。
  `/lobbytoys debug` 会输出插件版本、手持道具上的 `toy-id` / `toy-look` / 旧标记，以及当前配置的期望指纹，排障先用它。
- **HubCore 集成**：`HubCore` 的 `MenuLayout#ensureToysMenuEntry()` 在检测到本插件时，自动在主菜单第一个空槽放
  「小玩具」（PLAYER_HEAD，动作 `cmd:lobbytoys menu`，所有人可见）；已有同动作条目就不重复添加。
  **改 HubCore 的这处逻辑 ⇒ 按仓库规矩所有 jar 要一起重传。**
- **配置**：`server/plugins/LobbyToys/config.yml`
  - `worlds`（允许使用的世界，默认 `world`）、`give-on-join`（自动发道具）、`item-slot`（优先槽位 0-8）
  - `spin-degrees-per-tick`（4.0 = 4.5 秒一圈）
  - `squash-amount`（弹跳时模型最多缩小多少，0.15 = 最扁时 85%）、`squash-period-ticks`（弹跳周期，40 刻 = 2 秒）；
    `squash-amount: 0` = 关闭弹跳
  - `shrink-scale`（缩小药水把玩家缩到原来的多少，0.2–1.0，默认 0.5）
  - `piano.enabled` / `volume` / `min-octave` / `max-octave` / `message`：钢琴开关、音量、八度范围（默认 C3-C5）和坐上提示；
    钢琴登记在 `pianos.yml`（服务器数据，上传时不要覆盖）。W/S（±1 半音）和 A/D（±1 八度）都是固定的按住修饰，没有额外配置。
  - `cooldown-millis`（右键开关冷却）
  - `hide-from-owner`（默认 **false**：第三人称能看到自己的分身；设为 true 只给其他玩家看）。
    **注意**：这个默认值只在配置里没有该键时生效；旧版生成的 `plugins/LobbyToys/config.yml` 里可能还是 `true`，
    需要手动改成 `false` 再 `/lobbytoys reload`（reload 会立刻对已在场的分身生效，不用重新开关）。
  - `toys.<id>`：**名字 `name`、代表道具 `material`、药水 `potion`、描述 `lore` 都在这里改**，支持 `&` 颜色代码；
    名字与 lore 统一用 `Chat.noItalic`（**正体**，Minecraft 默认把物品名渲染成斜体）。
    材质名写错/留空会自动回退默认值**并在控制台打警告**（不会加载失败）。键名（`clone`）是玩具 id，不要改。
    注意**没有 `WATER_BOTTLE` 这个材质**：水瓶要写 `material: POTION` + `potion: WATER`；`potion` 只对
    `POTION / SPLASH_POTION / LINGERING_POTION` 生效。
- **玩具切换菜单**：`/lobbytoys menu` 或主菜单「小玩具」。图标来自 `ToyType` + `ToyRegistry`；点一下即切换，
  选中项存在玩家 PDC（`selected-toy`），换服/重进后仍然记得；物品栏里已有的玩具会原地替换，没有就补一个。
- **常改文件**：
  | 需求 | 文件 |
  | --- | --- |
  | 分身生成/隐身/跟随/自转/缩放弹跳/清理 | `LobbyToys/src/main/java/com/lobbytoys/CloneManager.java` |
  | 缩小药水的缩放切换与自动恢复 | `LobbyToys/src/main/java/com/lobbytoys/ShrinkManager.java` |
  | 玩具种类与缺省名字/道具/描述 | `LobbyToys/src/main/java/com/lobbytoys/ToyType.java` |
  | 从 config 读 `toys.<id>`（外观覆盖） | `LobbyToys/src/main/java/com/lobbytoys/ToyRegistry.java` |
  | 道具/菜单图标/选中持久化 | `LobbyToys/src/main/java/com/lobbytoys/ToyItems.java` |
  | 玩具切换 GUI | `LobbyToys/src/main/java/com/lobbytoys/ToyMenu.java` |
  | 右键/丢弃/进世界/进出服/补发道具 | `LobbyToys/src/main/java/com/lobbytoys/ToyListener.java` |
  | 钢琴登记 / 音阶 / 八度 / 音色 / 发声 | `LobbyToys/src/main/java/com/lobbytoys/PianoManager.java` |
  | 钢琴菜单 GUI / 背包整理 | `LobbyToys/src/main/java/com/lobbytoys/PianoMenu.java` |
  | 哈基米马尔科夫歌词 | `LobbyToys/src/main/java/com/lobbytoys/HachimiLyrics.java` |
  | 哈基米转移概率表 | `LobbyToys/src/main/resources/hachimi-markov.json` |
  | 钢琴登记读写（pianos.yml） | `LobbyToys/src/main/java/com/lobbytoys/PianoRegistry.java` |
  | 快捷栏 1-9 / 复位槽 / W-S-A-D 输入 | `LobbyToys/src/main/java/com/lobbytoys/PianoListener.java` |
  | 钢琴/普通椅子的右键、坐下、起身 | `LobbyToys/src/main/java/com/lobbytoys/ChairListener.java` |
  | 命令与补全 | `LobbyToys/src/main/java/com/lobbytoys/ToyCommand.java` |
  | 刮刮乐会话/屏幕生成/奖品发放/事件 | `LobbyToys/src/main/java/com/lobbytoys/scratch/ScratchManager.java` |
  | 刮刮乐地图像素、涂层、格子揭晓判定 | `LobbyToys/src/main/java/com/lobbytoys/scratch/ScratchCard.java` |
  | 刮刮乐配置解析与权重抽奖 | `LobbyToys/src/main/java/com/lobbytoys/scratch/ScratchSettings.java` |
  | 刮刮乐左键/误触事件接入 | `LobbyToys/src/main/java/com/lobbytoys/scratch/ScratchListener.java` |
  | 头顶骑乘（坐上/下来/甩飞/游戏状态检查） | `LobbyToys/src/main/java/com/lobbytoys/HeadSitManager.java` |
  | 头顶骑乘的右键/Shift/下线/死亡/换世界 | `LobbyToys/src/main/java/com/lobbytoys/HeadSitListener.java` |
  | 刮刮乐奖品揭晓事件（给其他插件监听） | `LobbyToys/src/main/java/com/lobbytoys/scratch/ScratchCardPrizeEvent.java` |
  | 配置读取 | `LobbyToys/src/main/java/com/lobbytoys/Settings.java` |
  | 主菜单自动加入口 | `HubCore/src/main/java/com/hub/menu/MenuLayout.java#ensureToysMenuEntry` |
- **加一个新玩具**：`ToyType` 加一项（缺省外观）→ 在 `config.yml` 的 `toys.<新id>` 里配名字/道具/描述 →
  `ToyMenu` 自动多一个图标（自动居中排布）→ 在 `ToyListener#onInteract` 的 `switch (type)` 里加分支实现效果。
- **实现要点（为什么不用封包库）**：`Mannequin` 是服务端实体，它的位置/朝向本来就是服务端状态，附近所有玩家都会同步看到；
  所以「在别人眼里旋转」不需要 PacketEvents/ProtocolLib。真人身形只用 `INVISIBILITY` 药水（无粒子、无图标、无 HUD 图标）藏起来，
  **从不调用 `player.setRotation(...)`**，所以玩家本人和旁观者的镜头都不会被转动。
- **常见坑 / 能力边界**：
  - **原版客户端对玩家类实体只有等比缩放**（`Attribute.SCALE`），没有分轴缩放，所以做不到「垂直压扁的同时变宽」。
    现在的弹跳是整体缩小再恢复（`squash-amount`），视觉上是「压一下」；要真正的 squash-stretch 只能上资源包 +
    `ItemDisplay` 自定义人形模型（还需为非等比 `Transformation` 做模型），本插件没有走这条路。
  - **右键只触发玩具**：`onInteract` 注册在 `LOWEST` 且不跳过已取消，先于其他插件取消并 `DENY` 交互/使用，
    所以水瓶不会喝水、食物不会进食、方块不会放置；另有 `PlayerItemConsumeEvent` 兜底。
  - **进游戏自动结束**：`HubAPI.gameOf(uuid)` 非空（小游戏上报了状态）时，`CloneManager` 每 20 刻收回分身并移除隐身，
    `refillAll` / `giveLater` 不再补发玩具。天坑的战斗区域就在主城世界 `world` 内，换世界检测不到，所以用 HubAPI 的游戏状态判断。
    **云间漫步是例外**：它虽然也上报状态，但属于主城活动，`isPlaying` 对「云中漫步」返回 false，玩具照常可用。
  - **分身不参与推挤**：分身与玩家同坐标，所以 `configure` 里同时设了 `setCollidable(false)`、`setNoPhysics(true)`，
    并把它加入计分板队伍 `lobbytoys`（`COLLISION_RULE = NEVER`），否则原版实体分离会把玩家顶开。
  - 分身**空手**（`configure` 里 `getEquipment().clear()`），不会拿着物品栏里的玩具。
  - **改道具构造后一定要确认 `stack.setItemMeta(meta)`**：1.1.0–1.1.3 的 `base()` 漏了这一句，
    导致道具丢显示名/头颅皮肤（客户端显示成「玩家的头」），而外观指纹仍与配置一致、刷新逻辑不会重建——
    1.1.4 已修复，并用 `v2|` 指纹前缀强制旧道具重建。
  - **旧道具自动换新**：道具 PDC 里存了一个「外观指纹」（`lobbytoys:toy-look` = 材质|名字|描述）。
    进服时和每 5 秒的兜底任务里，只要指纹和当前配置不一致就原地重建；1.0.0 用的旧标记 `lobbytoys:clone-toy`
    也认，会被当作分身在第一次检查时迁移成新道具。所以改完配置**不 reload 也会在 5 秒内生效**（reload 是立刻生效）。
  - 分身位置 = 玩家位置（每刻 teleport），所以玩家与分身在同一个点。`hide-from-owner: false` 时第一人称可能看到分身模型内壁，
    受不了就改回 `true`（代价是 F5 看不到自己）。
  - 隐身是药水效果：如果玩家原本就处于隐身（记录在 `Session.hadInvisibility`），收回时不会移除它。
  - 离开 `worlds` 列表的世界、死亡、退出、插件卸载都会自动收回并恢复可见。
  - 分身 `persistent=false`，重启服务器不会残留；卡在世界里可用 `/lobbytoys off` 或直接 `kill @e[type=mannequin]`。
  - 主城 `lock-inventory` 关闭时玩家能挪道具，但丢弃已被拦截（`PlayerDropItemEvent` 取消）。
  - 菜单里点击全部被取消（含玩家背包格），不会把图标带出去。
  - 和 HubCore 无代码依赖：本插件只读自己的 `worlds`；`/hub` 清背包后，5 秒内的兜底任务会把道具补回第 `item-slot` 格。
- **验证方法**：
  1. 主城进服，快捷栏第 9 格（slot 8）出现配置里指定的小玩具道具（默认玩家头颅）。
  2. 右键：**F5 第三人称能看到分身跟着你走、原地自转、周期性地压扁/恢复**，分身空手；本人镜头方向不会被转动。
  3. 再右键收回，分身消失、本体恢复可见。
  4. 打开主菜单，点「小玩具」→ 弹出切换菜单，点图标提示「已切换」，物品栏里的玩具被替换；
     **切换玩具会把上一个玩具的效果收掉**（例如从分身切到缩小药水，分身会先收回）。
  5. 改 `config.yml` 的 `toys.clone.name/material/lore` → `/lobbytoys reload`：在线玩家物品栏里的玩具会被**原地重建**成新外观
     （`ItemStack` 材质创建时固定，所以必须重建；reload 时会遍历在线玩家替换，无需手动重新拿）。
  6. 在非 `world` 世界右键：动作栏提示「分身玩具只能在主城使用」。
  7. 缩小药水：右键身形变小、碰撞箱同步变小；再右键恢复；离开主城/进游戏会自动恢复。
     `/lobbytoys debug` 里 `shrink-scale` 相关行为不单独输出，但可在 `config.yml` 核对。
  8. 刮刮乐：`/lobbytoys scratch` → 面前 2.5 格处出现一张灰色卡面（3 行 × 3 列）；
     **按住左键**扫过卡面，涂层被擦掉、露出底色；刮开某格到阈值后动作栏提示「第 x 行第 y 列：奖品」，
     物品进背包、配置的 `sound/message/commands` 生效。
     `/lobbytoys scratch 2 4` 可临时改成 2 行 4 列；`/lobbytoys scratch close` 收回。
     无 `lobbytoys.scratch` 权限的玩家执行会提示没有权限（默认所有人都有；要限制就装权限插件给对应组设 false）。
  9. 钢琴：管理员对准楼梯执行 `/lobbytoys piano`（提示已登记钢琴）→ 空手右键坐下 →
     主城「小游戏菜单」和玩具被收走，第 9 格出现「钢琴菜单」→ 右键钢琴菜单打开 GUI：
     上两行 18 种音色（含「哈基米」），中间两行 12 个根音的大调/小调；点一下即切换 →
     按 `1`-`8` 依次听到当前调式的 Do ... 高八度 Do；每按完一个音快捷栏自动跳第 9 格，
     再按同一个数字键仍能响（连按测试）→ 按住 `A`/`D` 降/升八度、按住 `W`/`S` 升/降半音 →
     选「D 大调」后按 1 应为 D4，选「A 小调」后按 1 应为 A4 → `Shift` 起身：
     菜单关闭，主城菜单/玩具回到原槽位；再执行一次 `/lobbytoys piano` 取消钢琴，椅子仍可正常坐。
- **未确认 / TODO**：
  - 无客户端环境，**缩放弹跳的实际手感、第一人称穿模程度未实机验证**；太跳就调小 `squash-amount`、
    调大 `squash-period-ticks`，或设 `squash-amount: 0` 关掉。
  - 未确认离线模式 + SkinsRestorer 下 `player.getPlayerProfile()` 是否总能带上皮肤纹理；若分身是默认皮肤，
    先查 SkinsRestorer 是否已经给该玩家注入纹理。
  - 钢琴未实机验证（重点）：
    - `PlayerInputEvent` 在骑乘/坐椅时是否仍由客户端发包需要进服确认；`/lobbytoys debug` 会显示
      “坐 C4 · 移调 +0 · 按住 W/无”，按 W/S/A/D 时看这一行有没有变化。若骑乘时不发，A/D/W/S 会无效，
      只能改回热键或封包方案。
    - 1-8 按完强制切到第 9 格：Paper 的 `PlayerInventory#setHeldItemSlot` 会发 `ClientboundSetHeldSlotPacket`
      （已查 Paper 源码），但客户端回声和极快连按的手感要实测。
    - 第 9 格是钢琴菜单，不是空槽；`ToyListener` 在坐椅/骑乘时不再补发玩具，避免把菜单顶掉。
      菜单/玩具通过 PDC `gamehub:menu-item` 和 `lobbytoys:toy-id` 识别，HubCore/ToyItems 改 key 时要同步。
    - 背包快照按原槽位恢复；如果玩家在钢琴上把别的物品塞进第 9 格/GUI 里，恢复时以快照为准。
    - GUI 的 54 格布局、点击切换、菜单物品防丢未实机验证；`PianoMenu` 的 `Holder` 和点击 slot 要按实际 54 格核对。
    - 八度 3/5 可能超出音符盒 0.5-2.0 音域（仍能播放，只是偏高/偏低）；嫌尖就调小
      `piano.max-octave`。右键点不到脚下方块时，可把 `chairs.seat-height` 调低（0.4）。
    - 「哈基米」需要 `LobbyToys/resourcepack/LobbyToys-Hachimi.zip`（15 个音节 OGG）；
      `pack_format` 按 26.2 写成 88，未实机验证客户端是否直接接受。若提示版本不兼容，按客户端资源包格式号改。
      采样来自 `assets/samples/`，已截到 0.5 秒内，觉得某个音节不合适可以替换
      `sounds/hachimi/<pinyin>.ogg`；马尔科夫链只负责选音节，不改变音高。
