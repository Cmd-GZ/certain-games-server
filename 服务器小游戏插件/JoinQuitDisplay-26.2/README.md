# JoinQuitDisplay 3.1.0 — Paper 26.2

Velocity 感知的加入/退出播报插件，带 **PlayerTitles 装备称号**（未装时回退到权限称号）、RGB 颜色、音效和 `/jqdisplay` 管理命令。

> 这是 **Paper 26.2** 专用构建，需要 **Java 25**。
> 1.8.8 服务器请使用 [`1.8pvp服插件/JoinQuitDisplay`](../1.8pvp服插件/JoinQuitDisplay/README.md) 构建的 `JoinQuitDisplay-1.8.8-3.0.0.jar`，两个构建不能混用。

## 为什么有两个 jar

Paper 1.8.8 和 Paper 26.2 的 Bukkit/Adventure API 差异很大：

| | 1.8.8 构建 | 26.2 构建 |
|---|---|---|
| Java | 8 | 25 |
| 颜色 | 经典 `&` 颜色 | 经典 `&` + RGB hex |
| 消息 API | `String` | Adventure `Component` |
| 称号 | 权限规则 + 字符串 | PlayerTitles 装备称号 + 权限规则，Adventure 组件 |
| 通道 | `jqdisplay:event` | `jqdisplay:event` |

两边的 `config.yml` 键名、占位符、命令和二进制协议保持一致；Velocity 端只装一个 `JoinQuitBroadcast` 即可同时服务两种后端。

## 安装

1. 安装 **Java 25**（Paper 26.2 要求）。
2. 把 `JoinQuitDisplay-26.2-3.1.0.jar` 放进 Paper 26.2 的 `plugins/`。
3. 把 `JoinQuitBroadcast-3.1.0.jar`（来自 [`velocity代理插件/JoinQuitBroadcast-Velocity`](../../velocity代理插件/JoinQuitBroadcast-Velocity/README.md)）放进 Velocity 的 `plugins/`。
4. 启动一次，生成 `plugins/JoinQuitDisplay/config.yml`，按需修改。
5. `/jqdisplay reload` 或重启生效。

### 可选：PlayerTitles 称号

在本服 `plugins/` 放入 `PlayerTitles`（`plugin.yml` 声明了 `softdepend: [PlayerTitles]`，
它存在时先于本插件加载）：

- 玩家装备的称号会成为 `%title%`，并保留 PlayerTitles 自己的颜色、渐变和 hover。
- 玩家没有装备称号、或没装 PlayerTitles 时，才回退到 `titles.entries` / `titles.default`。
- 退出消息在玩家离线后到达，插件会用 UUID 通过 `getTitleComponent(UUID)` 取称号，
  所以退出时也能显示正确称号。
- PlayerTitles 1.4.x / 1.5.x 都提供 `com.example.playertitles.api.TitleProvider`，
  本插件通过 ServicesManager 反射获取，不硬依赖、不会因版本差异崩溃。

Velocity 端建议使用 3.1.0（修复了 26.2 configuration 阶段丢包问题；通道为 `jqdisplay:event`，15 字符，兼容 1.8.8 的 20 字符上限）。

## 工作模式

| 模式 | 行为 | 适用场景 |
|---|---|---|
| `proxy` | 只显示 Velocity 发来的事件 | 生产环境，所有后端都装 Velocity 插件 |
| `local` | 只显示本服 `PlayerJoinEvent` / `PlayerQuitEvent` | 没有 Velocity 插件 |
| `auto` | 优先代理事件；`local-delay-ticks` 后没收到代理事件才用本服事件兜底 | 推荐，兼容单服和代理 |

`auto` 模式下，Velocity 在玩家转服时发送 `SWITCH` 事件，目标服收到后会取消本地兜底，不会误报“加入”。如果 `SWITCH` 比目标服的 `PlayerJoinEvent` 先到，插件会在 5 秒内记住这次切换并跳过本地加入兜底，避免竞态误报。

## 配置

```yaml
mode: auto
server-name: ""

join:
  enabled: true
  message: "&a[+] %title%%player% &7加入了服务器 &8| &7在线: &f%online%"

quit:
  enabled: true
  message: "&c[-] %title%%player% &7离开了服务器 &8| &7在线: &f%online%"

titles:
  enabled: true
  prefer-playertitles: true
  default: ""
  entries:
    - permission: "group.vip"
      priority: 100
      text: "&6[VIP] "
    - permission: "group.admin"
      priority: 200
      text: "&c[管理] "

suppress-native-messages: true
local-delay-ticks: 20
dedupe-seconds: 5
log-to-console: true
sounds:
  enabled: false
  join: LEVEL_UP
  quit: NOTE_BASS
  volume: 0.6
  pitch: 1.2
```

### 颜色

- 经典颜色：`&a`、`&c`、`&l`、`&r` 等。
- RGB：`&#FF8800`，或逐字符 `&x&F&F&8&8&0&0`。
- 颜色码作用于后面的文本；新的颜色码会重置格式。
- PlayerTitles 的称号是构造好的组件，原样插入，不被 `&` 解析影响。

### 占位符

| 占位符 | 含义 |
|---|---|
| `%player%` | 玩家名 |
| `%displayname%` | 玩家显示名（含队伍/聊天插件前缀） |
| `%title%` | 称号：装了 PlayerTitles 时是装备称号（带 `[...]`），否则按 `titles.entries` 解析 |
| `%online%` | 代理事件中是全网在线数；本地/测试中是本服在线数 |
| `%server_online%` | 本服在线数 |
| `%world%` | 玩家所在世界 |
| `%server%` | `server-name`，留空时使用服务端名 |

如果消息写了 `%player%` 但没写 `%title%`，称号会自动插在玩家名前面。玩家名/显示名作为纯文本插入，不能注入颜色代码。

### 称号

**优先级 1：PlayerTitles（`titles.prefer-playertitles: true`，默认）。** 装了 PlayerTitles
且玩家装备了称号时，`%title%` 就是 `getTitleComponent(UUID)` 返回的组件（形如
`[内测元老]`，颜色由 PlayerTitles 决定，玩家没装备时为空）。

**优先级 2：权限规则。** 没有 PlayerTitles、玩家没装备称号，或把
`prefer-playertitles` 设为 `false` 时，`titles.entries` 按 `priority` 从高到低排序，
第一个玩家拥有对应权限的规则生效；`permission` 留空表示默认规则。没有规则匹配时使用
`titles.default`。`titles.enabled: false` 会让两种情况都为空。

`prefer-playertitles: false` 适合从 3.0.0 平滑升级，或想用权限前缀（如 `[VIP]`）代替
PlayerTitles 装备称号的服务器。

### 音效

`LEVEL_UP`、`NOTE_BASS` 等 1.8.8 旧名称会自动映射到现代音效键；也可以直接写 `entity.player.levelup`、`block.note_block.bass`。写错只警告一次并禁用该音效。

## 命令与权限

| 命令 | 说明 |
|---|---|
| `/jqdisplay` / `/jqdisplay status` | 查看模式、通道、开关、称号来源、缓存 |
| `/jqdisplay reload` | 重载配置（取消所有延迟任务并刷新称号缓存） |
| `/jqdisplay test <join\|quit> [player]` | 广播一条测试消息；控制台必须指定在线玩家 |
| `/jqdisplay title [player]` | 查看玩家称号：来源（PlayerTitles/权限规则）、显示内容、纯文本、规则列表；支持离线玩家（服务器 usercache 里有记录即可） |
| `/jqdisplay debug` | 查看通道注册、PlayerTitles 绑定状态和内部计数 |

权限：`joinquitdisplay.command`，默认 OP。

## 协议

通道：`jqdisplay:event`，自定义 payload，版本 1。

| 字段 | 类型 | 说明 |
|---|---|---|
| version | byte | 固定 1 |
| type | byte | 1=JOIN，2=QUIT，3=SWITCH |
| player UUID | 2 × long | most/least |
| name | UTF | 最多 64 字符 |
| online | int | 代理全网在线数；本地事件为本服在线数 |

`SWITCH` 只用于取消目标服的本地兜底，不显示消息。

## 构建

需要 JDK 25：

```powershell
mvn -f pom.xml package
```

产物：`target/JoinQuitDisplay-26.2-3.1.0.jar`。

没有 Maven 时，可用 JDK 25 + Paper 26.2 依赖手工编译：

```powershell
javac --release 25 -encoding UTF-8 -cp "paper-libs/*" -d target/classes (Get-ChildItem src/main/java -Recurse -Filter *.java).FullName
Copy-Item src/main/resources/* target/classes -Recurse -Force
jar --create --file target/JoinQuitDisplay-26.2-3.1.0.jar -C target/classes .
```

## 测试

`src/test/java/dev/lead/joinquitdisplay/DisplayComponentTest.java` 是无 JUnit 的 28 项组件测试，
覆盖事件解码、经典/RGB 颜色、占位符、防注入、组件称号颜色保留和配置默认值。

```powershell
java -cp "target/classes;target/test-classes;paper-libs/*;<guava.jar>" dev.lead.joinquitdisplay.DisplayComponentTest
```

已在 Paper 26.2-135 上验证：插件加载、`mode=AUTO`、通道注册、PlayerTitles 1.5.0 绑定、
`/jqdisplay status|debug|title`（含离线玩家）、`/jqdisplay reload` 正常。

## 排错

- **插件显示红色 / 无法加载**：确认服务端是 Paper 26.2，Java 是 25，使用的是 `JoinQuitDisplay-26.2-3.1.0.jar`。
- **没有消息**：先看 `/jqdisplay status` 的 `mode` 和 `通道注册`；`proxy` 模式必须有 Velocity 事件。
- **重复消息**：保持 `suppress-native-messages: true`；`auto` 模式检查 `local-delay-ticks` 是否太小。
- **转服误报加入**：确认 Velocity 端是 3.0.0+（推荐 3.1.0，会发送 `SWITCH`），且目标服没有把 `mode` 设为 `local`。
- **装了 PlayerTitles 却显示权限称号**：`/jqdisplay status` 的 `称号来源` 应为 `PlayerTitles`；
  否则看启动日志里是 `PlayerTitles detected`、`exposes no TitleProvider` 还是 `not installed`。
  也检查 `plugins/PlayerTitles/titles.yml` 的 `players:` 是否给该 UUID 分配了称号。
- **称号显示成 `[称号]名字` 没有空格**：PlayerTitles 返回的是自带方括号的组件，
  在模板里写成 `%title% %player%` 即可。
- **中文乱码**：26.2 构建使用 UTF-8 读取 Paper 配置；如仍乱码，确认文件本身保存为 UTF-8。
