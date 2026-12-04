# HubNPC —— 主城 NPC

> 用 Paper 26.2 自带的 `Mannequin`（人形实体）做 NPC：不会掉、不会被打、不会被实体推挤，
> 右键执行任意指令，皮肤走 SkinsRestorer。

## 速查卡

- 入口：`HubNPCPlugin` → `NpcManager`（生成/持久化/皮肤/右键指令）、`NpcCommand`（`/npc`）、
  `NpcListener`（右键与保护）、`Text`（颜色与渐变解析）、`SkinService`（SkinsRestorer）。
- 数据文件：`server/plugins/HubNPC/npcs.yml`（**运行时由服务器自己保存，上传时不要覆盖**）。
- 依赖：Paper 26.2；`softdepend: [SkinsRestorer]`（没有皮肤插件时只能生成默认皮肤）。
- 命令：`/npc`，别名 `/hubnpc`，权限 `hubnpc.admin`（默认 OP）。

## 命令

```
/npc create <id> <名字> [位置]        生成 NPC；不写位置=玩家脚下，并转身面向玩家
/npc skin <id> <玩家名>               加载该玩家皮肤（SkinsRestorer）
/npc skin <id> reset                  恢复默认皮肤
/npc command add <id> <指令>          添加右键执行的指令（可多条，按顺序执行）
/npc command list <id>                查看右键指令
/npc command remove <id> <序号>       删除某一条
/npc command clear <id>               清空
/npc rename <id> <新名字>             改名（同样支持颜色与渐变）
/npc desc <id> <文本>                 设置名字下方的副标题（同样支持颜色与渐变）
/npc desc <id> clear                  清除副标题（不会留下空白行）
/npc move <id> [位置]                 移动 / 改朝向
/npc list                             列出全部 NPC（含是否已加载）
/npc info <id>                        详情
/npc tp <id>                          传送到 NPC
/npc reload                           重读 config.yml（朝向玩家开关/距离/刷新间隔），不动 npcs.yml
/npc cleanup [confirm]                列出未登记的副本实体；加 confirm 删除
/npc remove <id>                      删除 NPC 与实体
```

`位置` 的写法：

```
here                                  玩家当前位置
<x> <y> <z> [yaw] [pitch]             当前世界的坐标（yaw/pitch 不写就面向发指令的玩家）
<世界> <x> <y> <z> [yaw] [pitch]      指定世界（如 world、world_gtb）
at <世界> <x> <y> <z> ...             同上，`at` 可省略
```

`<id>` 是管理用的唯一标识（不能有空格和点，最长 32），和显示名字无关。
带空格的名字用英文双引号包起来，例如 `/npc create shop "商店 老板"`。

## 名字颜色与渐变

NPC 名字、副标题（`/npc desc`）、`/npc rename`、提示消息共用 `Text` 的解析，支持混用：

| 写法 | 效果 |
| --- | --- |
| `&6` `&l` `&r` … | 传统颜色/格式代码 |
| `&#FFAA00` | 单色十六进制 |
| `{#FFAA00}` | 单色十六进制（简写） |
| `<gradient:#FF0000:#00AAFF>文字</gradient>` | 渐变（MiniMessage 语法） |
| `{#FF0000:#00AAFF}文字{/}` | 渐变简写 |

例子：

```
/npc create guide &6&l新手向导
/npc create shop &#FFAA00杂货店
/npc create master "{#FF5555:#55AAFF}技能大师{/}" 100 64 200 180 0
```

## 右键指令

- 默认以**玩家身份**执行；以 `console:` 开头则由后台执行。
- 也可以显式写 `player:` 前缀。
- 占位符：`{player}` 玩家名、`{npc}` NPC 的 id、`{world}` 玩家所在世界。
- **`server <子服名>` 走代理端切服**：本服命令表里没有 `/server`，`dispatchCommand` 永远找不到它。
  这条指令由 HubNPC 直接向代理端发 `BungeeCord` 插件消息的 `Connect`，Velocity / BungeeCord 收到后切服；
  payload 只有两个字段：`Connect` + 目标服名（**不能带玩家名**，多了 Velocity 会把玩家名当服名静默忽略；
  要指定其他玩家才用 `ConnectOther`）；
  前缀可写 `server` 或 `player:server`，`console:server` 无效（后台没有对应玩家）。
  要求代理端开着 bungee 插件消息通道（Velocity 的 `bungee-plugin-message-channel`，默认 `true`），
  `<子服名>` 必须是代理端注册过的服务器名（Velocity 的 `velocity.toml` → `[servers]`）。
  点完没反应时看 Paper 控制台：发送成功打 `NPC 切服：<玩家> -> <子服>`；
  通道不存在会打 warning 并列出该玩家连接上已注册的全部通道——说明代理端没开这个通道
  （或者玩家是直连 Paper 服、没走代理）。注意：玩家自己输入 `/server` 是代理端直接处理的，
  能成功并不代表插件消息通道可用。
  切服前还会给玩家打元数据 `hubnpc:transferring`（15 秒 TTL），JoinQuitBroadcast 读到它就不播
  「离开了服务器」——转服在后端只表现为一次普通退出，只能这样区分。

```
/npc command add shop console: say 欢迎来到杂货店
/npc command add shop shop open
/npc command add guide tell {player} 你好，我是新手向导
/npc command add arena server minigame
```

NPC 右键有 400ms 防连点冷却；只处理主手。

## 生成后的实体属性

`apply()` 里统一设置（区块重新加载时会再套一遍）：

- `setImmovable(true)`：**不会被其他实体/玩家推挤**（NBT `immovable:1b`）
- `setGravity(false)`、`setSilent(true)`、`setInvulnerable(true)`、`setCollidable(false)`
- `setPersistent(true)`、`setRemoveWhenFarAway(false)`：重进服务器还在
- `setSkinParts(allParts)`、`setAI(false)`
- 副标题（描述行）存 `npcs.yml` 的 `description`；**没有副标题时必须传 `null`**，
  传空组件会在客户端渲染成一行空白。清除用 `/npc desc <id> clear`。
- 名字组件 + 可见名牌；皮肤 profile 存在实体 NBT 和 `npcs.yml` 里，重启后不用重新联网拉取。

## 朝向玩家

玩家走近时 NPC 会转头看向他，走远后恢复 `/npc create`、`/npc move` 设定的朝向。
配置在 `server/plugins/HubNPC/config.yml`（首次启动自动生成）：

```yaml
look-at-player:
  enabled: true    # 关掉后 NPC 始终不动
  range: 8.0       # 玩家进入多少格内开始看他
  interval: 10     # 刷新间隔（tick），20 tick = 1 秒
```

实现要点（`NpcManager`）：

- 每 `interval` tick 遍历全部 NPC，只在**同一世界**找 `range` 内最近的玩家；
  隐身观察者（`GameMode.SPECTATOR`）不参与。
- 朝向按「NPC 眼睛 → 玩家眼睛」算 yaw + pitch；**头部和身体分开写**：
  `setRotation(yaw, pitch)` 管头，`setBodyYaw(yaw)` 管身子，只写前者会变成「头扭过来、身子不转」。
- 角度变化小于 0.5° 时不发包；NPC 所在区块未加载时直接跳过。
- 找不到玩家（或 `enabled: false`）时用 `npcs.yml` 里存的 yaw/pitch 复位。
- 玩家在附近时用 `/npc move` 改朝向不会立刻看到效果（会被下一轮朝向玩家覆盖），
  等人走开就会显示新朝向；想固定朝向就把 `enabled` 关掉。
- 改完配置执行 `/npc reload` 立即生效，不用重启服务器；`/npc reload` 不读 `npcs.yml`，
  不会重建或覆盖已有 NPC。


## 副本实体清理

插件按实体上的 `hubnpc:npc-id` 标签认 NPC，而 `npcs.yml` 每个 id 只记**一只**实体 UUID。
用 WorldEdit / 结构方块复制粘贴 NPC 区域、或世界回档但数据文件没同步，会留下带标签的副本：
能右键执行同一套指令，但不会跟着玩家转（朝向任务只认登记的那只），而且 Mannequin 无重力会悬在原地。

`/npc cleanup` 列出所有**已加载区块里**带标签但不是登记实体的 Mannequin（id、坐标、UUID 前 8 位），
`/npc cleanup confirm` 才真正删除；删除只动实体，不改 `npcs.yml`。
副本在没加载的区块里时看不到，需要有人靠近那块区域再执行。

## 皮肤联动

`/npc skin <id> <玩家名>` 通过 SkinsRestorer 的 `SkinStorage#getPlayerSkin` 读取
textures 值+签名，异步请求后回主线程写入 `Mannequin#setProfile`。
取到的值同时存进 `npcs.yml`，皮肤插件暂时不可用时也能保持原皮肤。

## 本地验证（已做过）

在本地 `server/` 启动 Paper 26.2 实测：

- `/npc create testnpc &6Test 10 100 10` → 生成成功；
- `/data get entity <uuid>` 返回 `immovable:1b`、`NoGravity:1b`、`Invulnerable:1b`、`Silent:1b`、
  `CustomNameVisible:1b`、`BukkitValues.hubnpc:npc-id: testnpc`；
- 重启服务器后日志显示 `HubNPC 已启用，共 1 个 NPC`（数据从 `npcs.yml` 正常加载）；
- `/npc skin testnpc Notch` → 成功取到皮肤并写入；
- `/npc rename testnpc <gradient:#FF0000:#00AAFF>Grad</gradient>` → 控制台输出逐字渐变；
- `/npc command add/list/remove` 与 `/npc remove` 均正常，`npcs.yml` 随之更新。

未验证：真实客户端右键执行（本地无玩家客户端接入），逻辑走标准 `PlayerInteractAtEntityEvent`；
朝向玩家同理，只做了编译与配置自检，没在客户端里实际看转身效果。
`server <子服名>` 的 payload 已对照 Velocity v4.3.1 源码（`BungeeCordMessageResponder#processConnect`）核对：
`Connect` 只读目标服名一个字段；线上实际切服待验证。

## 注意

- `Mannequin` 是 26.2 的实体；在旧服务端上生成会提示“当前服务端不支持 Mannequin 实体”。
- 无人在附近时区块会卸载，`/npc list` 显示“未加载”是正常的；玩家靠近或执行
  `/npc move`、`/npc remove` 时会自动加载区块。
- 上传时只传 `HubNPC.jar`；`plugins/HubNPC/npcs.yml` 属于运行数据，**不要覆盖线上文件**。
