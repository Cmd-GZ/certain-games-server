# NpcMenu — Minecraft 1.8.8 NPC 菜单插件

纯发包实现的 NPC 插件：无需 ProtocolLib，也不会在服务端注册真实实体。
NPC 支持**右键打开菜单 / 执行指令**、**左键执行另一组指令**、头顶全息文字、视线跟随、正版皮肤自动拉取；
菜单道具点击后同样可以执行指令。**NPC 和菜单的全部内容都能在游戏内用指令或图形界面对着改**。

- 服务端：PaperSpigot / Spigot **1.8.8**（1.8.8-R0.1-SNAPSHOT，走 `v1_8_R3` NMS）
- 依赖：无（不用 Vault / PlaceholderAPI / SkinsRestorer / ProtocolLib）
- 已实测：真实 1.8.8 服务端上创建 NPC、左右键触发、菜单打开、菜单道具点击执行指令、中文显示、控制台改数据全部正常

---

## 一、安装

1. 把 `NpcMenu-1.0.0.jar` 丢进 `plugins/`。
2. 启动服务端，会生成 `plugins/NpcMenu/config.yml`。
3. 给自己 `npcmenu.admin`（OP 默认有）。

## 二、30 秒上手

```
/npc create shop 商店老板        # 在你脚下位置创建一个 NPC
/npc skin shop Notch             # 登录名是正版玩家就能自动拉皮肤
/npc holo shop add &e点我打开商店  # 头顶加一行全息文字

/menu create shop                # 新建菜单，默认 27 格
/menu title shop &8&l商店        # 菜单标题
/menu item shop 0 material DIAMOND_SWORD
/menu item shop 0 name &b&l武器
/menu item shop 0 cmd add give {player} diamond_sword 1
/npc menu shop shop              # 把菜单绑给 NPC

/npc edit shop                   # 或者直接开图形界面，所见即所得
```

右键 NPC = 执行右键指令 + 打开绑定菜单；左键 NPC = 执行左键指令。

## 三、指令

### `/npc`

| 指令 | 说明 |
| --- | --- |
| `/npc list` | 列出所有 NPC |
| `/npc create <id> [名字]` | 在当前位置创建（id 只能含字母数字 `_` `-`，1–32 位） |
| `/npc delete <id>` | 删除 |
| `/npc edit [id]` | 打开 NPC 图形编辑界面（`/npc edit` 直接开列表） |
| `/npc tp <id>` / `/npc tphere <id>` | 传送到 NPC / 把 NPC 拉到自己身边 |
| `/npc info <id>` | 查看全部属性 |
| `/npc name <id> <名字...>` | 改头顶名字，支持 `&` 颜色（1.8 客户端最多 16 字符，含颜色代码，超出会被截断） |
| `/npc skin <id> <正版名>` | 自动拉皮肤（异步、进磁盘缓存） |
| `/npc skin <id> value <textures> [signature]` | 手动填皮肤数据 |
| `/npc skinclear <id>` | 清除皮肤 |
| `/npc menu <id> <菜单id\|none>` | 绑定 / 解绑右键菜单 |
| `/npc cmd <id> <left\|right> add\|remove\|list\|clear [内容]` | 点击指令 |
| `/npc holo <id> add\|remove\|list\|clear [文字]` | 头顶全息文字（可多行，从上往下排） |
| `/npc perm <id> <权限节点\|none>` | 点击该 NPC 需要的权限 |
| `/npc cooldown <id> <秒>` | 每个玩家的点击冷却 |
| `/npc look <id>` | 切换“靠近时 NPC 转头看玩家” |
| `/npc reload` | 重载 config、NPC、菜单 |

### `/menu`

| 指令 | 说明 |
| --- | --- |
| `/menu list` | 列出所有菜单 |
| `/menu create <id>` | 新建菜单（默认 27 格、标题 `&8菜单`） |
| `/menu delete <id>` | 删除菜单（引用它的 NPC 会自动解绑） |
| `/menu edit [id]` / `/menu open <id> [玩家]` | 图形编辑 / 直接打开预览 |
| `/menu bind <菜单id> <npc id>` | 快速绑定 |
| `/menu title <id> <标题...>` | 标题，支持 `&` 颜色 |
| `/menu size <id> <1-6\|9-54>` | 1–6 当作行数，也可以直接写格数（9 的倍数） |
| `/menu permission <id> <节点\|none>` | 打开该菜单需要的权限 |
| `/menu item <id> <槽位> <动作> ...` | 编辑单个道具（见下） |

`/menu item` 的动作：`material <材质[:data]>`、`name <名字>`、`lore add|remove|set|clear|list`、
`cmd add|remove|clear|list`、`perm`、`amount`、`close`、`glow`、`sound`、`remove`。

控制台可用除 `/npc create|edit|tp|tphere` 以外的全部指令，方便远程改菜单。

## 四、图形界面（全部可点）

- **NPC 列表**（`/npc edit`）：左键编辑、中键传送、右键删除确认；底部有新建 / 重载 / 关闭 / 翻页。
- **NPC 编辑**：名字、皮肤（左键正版名拉取 / 右键手填 / 中键清除）、绑定菜单、左/右键指令、全息、权限、冷却、位置、视线跟随、删除。
- **菜单列表**（`/menu edit`）：左键编辑、中键预览、右键删除；底部可新建。
- **菜单编辑**：标题、大小、权限、进入道具编辑。
- **道具格子**：左键编辑道具、右键删除、右键空格新增；底部返回 / 关闭。
- **道具编辑**：材质、名字、Lore、指令、权限、数量、发光、点击后关闭、音效、删除。
- 所有需要输入文字的地方（名字、指令、Lore、皮肤 value 等）都会提示在聊天框输入，输入 `cancel` 取消，60 秒不输入自动放弃。

## 五、可执行动作（NPC 指令 / 道具指令通用）

每一行一个动作，支持前缀：

```
player:  give {player} diamond 1      以玩家身份执行（不带前缀的默认也是这个）
console: say 有人点了我              以控制台身份执行
connect: lobby                        让 Velocity / BungeeCord 把玩家送到 lobby 子服
message: &a你好，{player}            只给玩家发消息
broadcast: &e{player} 点开了商店      全服广播
sound: CLICK                          播放音效（Bukkit Sound 名，非法名字静默忽略）
close                                 关闭当前界面
open: shop                            打开另一个菜单
```

转服也可以直接写代理指令：`/server lobby` 会被自动识别并转成代理转服
（`/server` 是 Velocity 的指令，后端 Spigot 没有，直接执行只会得到“未知指令”）。
`server:` 前缀仍然是“以控制台身份执行”，别和转服混淆，转服用 `connect:`。

占位符：`{player}` `{world}` `{npc}` `{npc_name}` `{npc_world}` `{npc_x}` `{npc_y}` `{npc_z}`
（在菜单道具里 `{npc}` 可能为空，因为菜单也可能被 `/menu open` 直接打开）。

建议在道具指令里给消耗类操作加 `close`，避免玩家在界面里重复点。

## 六、配置 `config.yml`

```yaml
settings:
  view-distance: 48        # NPC 可见距离，超出后对客户端隐藏（进入再发包）
  look-close: true         # 靠近时 NPC 转头看玩家
  look-close-range: 8      # 转头距离
  click-cooldown-ms: 300   # 同一玩家连点的最小间隔
  skin-cache-days: 30      # 皮肤缓存天数
  skin-timeout-ms: 8000    # Mojang 接口超时
  debug: false
messages: ...              # 所有提示语都能改，支持 & 颜色和 {占位符}
```

文件按 **UTF-8** 读写（1.8.8 默认会用系统编码，插件已显式处理），中文直接写没问题。

## 七、数据文件

- `plugins/NpcMenu/npcs.yml` — NPC 位置、皮肤、菜单、指令、全息、权限、冷却…
- `plugins/NpcMenu/menus.yml` — 菜单标题、大小、权限、每个格子的道具与指令
- `plugins/NpcMenu/skins.yml` — 皮肤缓存（value/signature + 拉取时间）
- `plugins/NpcMenu/config.yml` — 配置与提示语

都可以手改后 `/npc reload`（`/menu reload` 同效）。

## 八、原理与注意事项

- NPC 是**纯数据包**的假玩家（`PacketPlayOutPlayerInfo` + `PacketPlayOutNamedEntitySpawn`），
  不会出现在 `/list`、不能被打、不占实体 id 表之外的资源；下线重进仍然在。
- 点击检测：插件给每个玩家的 netty 管线注入一个 handler 拦截 `PacketPlayInUseEntity`，
  命中光标下的 NPC 就吞掉这个包，所以**原版不会挥空**，也不会误伤。
- 因为 NPC 用的是离线 UUID（由 id 派生），服务端可能会为每个 NPC 生成一个
  `world/stats/<uuid>.json` 小文件，属正常现象，可随时删。
- 修正 NPC 实体时客户端会有一次极短的 ADD/REMOVE PlayerInfo（肉眼基本看不出）。
- 只支持 1.8.8；换 1.9+ 需要改 `v1_8_R3` 部分的发包与 `PacketPlayInUseEntity` 字段名。
- 服务器若是 `online-mode=false`，玩家 UUID 与正版不同；这不影响 NPC，只影响 `ops.json` 之类的原版功能。
- 皮肤拉取需要服务器能访问 `api.mojang.com` / `sessionserver.mojang.com`；拉不到可改用手填 `value`/`signature`。
- **Velocity/BungeeCord 转服**：`/server` 是代理端指令，后端 Spigot 不认识，所以 `player.performCommand`
  永远执行不到。插件改用 BungeeCord 插件消息通道发送 `Connect`，需要代理端满足：
  1. `velocity.toml` 里 `bungee-plugin-message-channel = true`（默认就是 true）；
  2. `connect:` 后面写 `[servers]` 里注册的子服名（大小写按配置写，通常全小写）；
  3. 玩家当前所在子服不能被代理踢出（例如目标子服处于维护状态时，代理会拒绝并踢人）。
  如果代理端关掉了这个通道，也可以装 `BungeeServers` / `ServerConnect` 之类的插件，
  把别的通道名告诉我，同样一行 `Connect` 消息即可。

## 九、从源码构建

```
NpcMenu/
├─ build.py                # 纯 javac + jar，不依赖 Maven
├─ src/main/java/...       # 源码
└─ src/main/resources/     # plugin.yml / config.yml
```

```powershell
cd NpcMenu
$env:SPIGOT_JAR = 'C:\path\to\paper-1.8.8-445.jar'
python build.py            # 输出 build\NpcMenu-1.0.0.jar
```

`build.py` 会自动找编译用的服务端 jar，顺序：环境变量 `SPIGOT_JAR` →
`..\Plugin_Bedwars\_testserver\cache\patched_1.8.8.jar` → 其他常见位置 / 本地仓库里的 `spigot-api`。
**本仓库里没有 `../Plugin_Bedwars/`，所以要用 `SPIGOT_JAR` 显式指定（如上）。**

## 十、文件结构

```
com.npcmenu
├─ NpcMenuPlugin          插件主类（装配、定时器、重载）
├─ PlayerListener         进服注入、退服清理、换世界刷新
├─ command/NpcCommand      /npc
├─ command/MenuCommand     /menu
├─ data/                  NpcData、MenuData、MenuItemData、Storage、SkinCache（YAML 持久化）
├─ npc/Skin, SkinFetcher   皮肤模型与 Mojang 异步拉取
├─ npc/NpcRenderer         发包显示、全息、视线跟随、距离显隐
├─ npc/ClickInterceptor    netty 层拦截右键/左键
├─ npc/NpcManager          NPC 增删改查 + 点击分发（权限/冷却）
├─ npc/ActionRunner        动作前缀解析执行
└─ menu/                   Gui 基类、监听器、菜单服务与 8 个编辑界面
```
