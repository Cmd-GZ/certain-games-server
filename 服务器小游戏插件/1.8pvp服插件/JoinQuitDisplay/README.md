# JoinQuitDisplay

Paper / Spigot **1.8.8** 的加入、退出提示插件。支持两种消息来源：

- **Velocity 代理事件**：配合 [JoinQuitBroadcast (Velocity)](../../../velocity代理插件/JoinQuitBroadcast-Velocity/README.md)，全服统一显示；
- **本服事件**：不装代理插件也能用 `PlayerJoinEvent` / `PlayerQuitEvent` 显示。

消息文案、称号、音效都在本插件配置，改完 `/jqdisplay reload` 即可，不需要重启代理。

## 兼容性

| 项目 | 版本 |
| --- | --- |
| Paper / Spigot | 1.8.8（API 1.8.8-R0.1-SNAPSHOT） |
| Java | 8+ |
| 可选代理端 | Velocity 3.5+ / 4.x，Java 17+ |
| 插件版本 | 3.0.0 |

> **26.2 服务器不要用这个 jar**
>
> 本构建只适用于 Paper / Spigot **1.8.8**。Paper **26.2** 需要 Java 25 和 Adventure API，
> 请使用 `JoinQuitDisplay-26.2` 目录下的独立构建；两者共用同一套配置语义和
> `jqdisplay:event` 协议。

> **重要：通道变更**
>
> 3.0.0 使用 `jqdisplay:event`（15 字符）。1.8.8 的自定义 payload 通道名最多 20 字符，
> 旧的 `joinquitbroadcast:event`（23 字符）在 1.8.8 上会被客户端/服务端拒绝。
> 因此 Velocity 端必须同时升级到 **JoinQuitBroadcast 3.0.0+**（当前为 `3.1.0`），它会把通道改成同一个名字。
> 两个 jar 的版本要配套使用。

## 功能

- 加入 / 退出消息，支持 `&` 经典颜色和格式代码。
- 三种模式：`proxy`、`local`、`auto`。
- 按权限解析称号，支持多规则和优先级；不依赖 PlayerTitles。
- 可选用 1.8.8 音效。
- 屏蔽 Paper 原生的加入 / 退出消息，避免重复。
- 代理事件和本服事件自动去重。
- 控制台日志（自动去掉颜色代码）。
- `/jqdisplay` 状态、重载、测试、称号、调试命令，带 Tab 补全。
- 配置始终按 UTF-8 读取，中文文案在 Windows 的 GBK 默认编码下也不会乱码。

## 安装

### 只有 Paper / Spigot（不用 Velocity）

1. 把 `JoinQuitDisplay-3.0.0.jar` 放进服务端 `plugins/`。
2. 启动服务器，生成 `plugins/JoinQuitDisplay/config.yml`。
3. 把 `mode` 改成 `local`，按需修改文案。
4. `/jqdisplay reload` 或重启。

### Paper + Velocity（推荐）

1. 把 `JoinQuitBroadcast-3.1.0.jar`（3.0.0+）放进 Velocity 的 `plugins/`，重启代理。
2. 把 `JoinQuitDisplay-3.0.0.jar` 放进**每一个** Paper 后端，重启后端。
3. 保持 `mode: auto`（或改成 `proxy`）。
4. 在任意后端执行 `/jqdisplay status`，确认：
   - `通道: jqdisplay:event`
   - `通道注册: on`
   - `模式: AUTO` 或 `PROXY`

代理会把同一个事件发给所有后端；每个后端只广播给自己服上的玩家，不会跨服重复。

## 工作模式

| 模式 | 行为 | 适用场景 |
| --- | --- | --- |
| `proxy` | 只显示 Velocity 发来的事件；收不到代理事件就不显示 | 所有后端都装了 JoinQuitBroadcast，想严格全服统一 |
| `local` | 只显示本服的 `PlayerJoinEvent` / `PlayerQuitEvent` | 单服，或没有 Velocity 插件 |
| `auto` | 优先代理事件；`local-delay-ticks` 后仍未收到代理事件，才用本服事件兜底；收到代理 `SWITCH` 时取消本地兜底，并在 5 秒内抑制可能早到的本地加入兜底 | 默认，兼容只装一边的情况 |

`auto` 模式在代理延迟较高时，可能先播本地消息，随后代理消息因去重被忽略；这时
`%online%` 是本服人数而不是全网人数。对人数准确性要求高时请用 `proxy`。

代理插件在 `/server` 转服时会发送 `SWITCH` 控制事件，后端收到后只取消本地延迟任务，
不会播报，因此 `auto` 也不会在目标服误报“加入”。如果 `SWITCH` 比目标服的
`PlayerJoinEvent` 先到，插件会在 5 秒内记住这次切换并跳过本地加入兜底，避免竞态误报。
如果转服方式让客户端彻底断开再重连，代理无法把它和真实退出/加入区分开，这种情况仍会播报。

## 命令与权限

根命令：`/jqdisplay`，别名由 `plugin.yml` 决定（默认只有 `jqdisplay`）。

| 命令 | 说明 |
| --- | --- |
| `/jqdisplay` / `/jqdisplay status` | 查看模式、通道、开关、缓存和注册状态 |
| `/jqdisplay reload` | 重新读取 `config.yml`（UTF-8），刷新称号缓存 |
| `/jqdisplay test <join\|quit> [player]` | 在本服模拟一条消息；不传玩家时用自己，控制台必须指定在线玩家 |
| `/jqdisplay title [player]` | 查看玩家当前的称号和匹配到的规则 |
| `/jqdisplay debug` | 查看通道注册、待执行任务、缓存和去重数量 |

权限：`joinquitdisplay.command`，默认 OP。

## 配置

完整配置见 [`src/main/resources/config.yml`](src/main/resources/config.yml)。生成后的文件在
`plugins/JoinQuitDisplay/config.yml`。

### 基础

```yaml
mode: auto
server-name: ""

join:
  enabled: true
  message: "&a[+] %title%%player% &7加入了服务器 &8| &7在线: &f%online%"

quit:
  enabled: true
  message: "&c[-] %title%%player% &7离开了服务器 &8| &7在线: &f%online%"
```

`server-name` 留空时使用服务端自己的 `server-name`（`Server#getServerName()`）。

### 占位符

| 占位符 | 含义 |
| --- | --- |
| `%player%` | 玩家名 |
| `%displayname%` | 玩家显示名（可能包含称号插件/队伍前缀） |
| `%title%` | 按 `titles.entries` 解析出的称号 |
| `%online%` | 代理事件中是全网在线数；本地模式/测试中是本服在线数 |
| `%server_online%` | 本服在线数 |
| `%world%` | 玩家所在世界；退出时是最后所在世界 |
| `%server%` | `server-name` 的值 |

如果模板里写了 `%player%` 但没写 `%title%`，称号会自动插在玩家名前面，兼容旧配置。

### 称号

```yaml
titles:
  enabled: true
  default: ""
  entries:
    - permission: "group.vip"
      priority: 100
      text: "&6[VIP] "
    - permission: "group.admin"
      priority: 200
      text: "&c[管理] "
```

- 按 `priority` 从高到低匹配，第一个玩家拥有权限的规则生效。
- `permission` 留空表示匹配所有玩家，通常放最后兜底。
- `text` 支持 `%player%`、`%displayname%`、`%world%`、`%server%`，也支持 `&` 颜色。
- `titles.enabled: false` 时 `%title%` 为空，也不再解析权限。

本插件不依赖 PlayerTitles；如果服务器装了称号插件，`%displayname%` 会带上该插件写入的
显示名。注意：26.2 构建（3.1.0 起）会优先使用 PlayerTitles 的装备称号，1.8.8 构建仍然只按
`titles.entries` 解析权限称号。

### 去重与延迟

```yaml
suppress-native-messages: true
local-delay-ticks: 20
dedupe-seconds: 5
log-to-console: true
```

- `suppress-native-messages`：是否把原生 join/quit 消息设为 `null`。保持 `true`，否则会看到两份。
- `local-delay-ticks`：`auto` 模式下本地事件延迟多少 tick 再播报，给代理事件留时间。20 tick = 1 秒，范围 0–200。
- `dedupe-seconds`：同一玩家同一类型事件在多少秒内只显示一次。0 表示关闭，范围 0–60。
- `log-to-console`：是否把最终消息去掉颜色后写入控制台。

### 音效

```yaml
sounds:
  enabled: false
  join: LEVEL_UP
  quit: NOTE_BASS
  volume: 0.6
  pitch: 1.2
```

`join` / `quit` 必须是 Bukkit 1.8.8 `Sound` 枚举名，例如 `LEVEL_UP`、`NOTE_BASS`、
`ORB_PICKUP`、`CLICK`。写错只会在控制台警告一次，对应音效禁用。
`volume` 范围 0.0–1.0，`pitch` 范围 0.5–2.0。

## 颜色

1.8.8 客户端只支持经典 `&` 颜色/格式代码（`&a`、`&l`、`&r` 等），**不支持** RGB hex
（`&#RRGGBB`）。写 hex 会原样显示或出现异常颜色。

## 消息协议

方向：Velocity → Paper。通道 `jqdisplay:event`，所有字段大端序，与
`DataInputStream` / `DataOutputStream` 一致：

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| protocol | `byte` | 协议版本，当前为 `1` |
| type | `byte` | `1` = 加入，`2` = 退出，`3` = 转服控制（不显示，只取消本地兜底） |
| uuidMost | `long` | 玩家 UUID 高 64 位 |
| uuidLeast | `long` | 玩家 UUID 低 64 位 |
| name | `UTF` | 玩家名，`writeUTF`，最长 64 字符 |
| online | `int` | 代理全网在线人数，保证 ≥ 0 |

解码失败（版本不符、类型未知、数据截断、名字为空或过长）会忽略该事件，并且只记录一次警告。

## 构建

有 Maven 时：

```bash
cd 服务器小游戏插件/1.8pvp服插件/JoinQuitDisplay
mvn clean package
```

产物：`target/JoinQuitDisplay-3.0.0.jar`。

当前机器没有 Maven 时，可以用本地 Spigot API 手工编译：

```powershell
javac --release 8 -encoding UTF-8 `
  -cp "..\.m2repo\org\spigotmc\spigot-api\1.8.8-R0.1-SNAPSHOT\spigot-api-1.8.8-R0.1-SNAPSHOT.jar" `
  -d target\classes src\main\java\dev\lead\joinquitdisplay\*.java
```

然后把 `src\main\resources\plugin.yml`、`config.yml` 复制进 `target\classes`，再
`jar cf target\JoinQuitDisplay-3.0.0.jar -C target\classes .`。

## 测试

组件测试（不需要服务器）：

```powershell
java -cp "target\classes;<spigot-api>;<snakeyaml>;<guava>;<commons-lang>" `
  dev.lead.joinquitdisplay.DisplayComponentTest
```

覆盖事件编解码、消息渲染、配置默认值和实际 `config.yml` 解析。当前结果为
`DisplayComponentTest OK (64 checks)`。

Paper 1.8.8 冒烟测试：把 jar 放进测试服的 `plugins/`，启动后确认日志出现

```text
[JoinQuitDisplay] JoinQuitDisplay enabled: mode=AUTO, channel=jqdisplay:event ...
```

并且没有 `Default system encoding may have misread config.yml` 警告。

## 排错

1. **完全没有消息**
   - `/jqdisplay status` 看 `通道注册` 是否为 `on`。
   - `mode: proxy` 时检查 Velocity 端 `JoinQuitBroadcast` 是否安装、是否 3.0.0。
   - 后端是否装了本插件；代理只会给装了插件的后端发消息。
2. **只有部分后端能看到**
   - 每个需要显示的后端都要装 `JoinQuitDisplay`。
3. **原生消息和插件消息同时出现**
   - 检查 `suppress-native-messages` 是否为 `true`。
4. **代理控制台出现 `did not accept ... event ...`**
   - 该后端没装 `JoinQuitDisplay`，或插件启动失败；看后端日志。
5. **中文乱码**
   - 3.0.0 已强制按 UTF-8 读取 `config.yml`；确认编辑器和保存编码是 UTF-8（无 BOM）。
6. **`/server` 转服时误报**
   - 使用 `proxy` 模式，或确认代理端是 3.0.0 并会发送 `SWITCH` 控制事件；正常转服不会在目标服误报“加入”。
   - `local` 模式没有代理事件，无法区分转服和真实加入/退出；客户端断开再重连的转服方式也无法区分。

## 从 2.0.0 升级

2.0.0 只支持 Paper 1.20+，使用了 Adventure / Component 和 hex 颜色，不能在 1.8.8 加载。
3.0.0 是面向 1.8.8 的重写：

- 移除 Adventure、Component、PlayerTitles 依赖；
  （26.2 专用构建 3.1.0 起重新接入 PlayerTitles，1.8.8 构建不接入）
- 只保留经典 `&` 颜色；
- 通道改为 `jqdisplay:event`，必须同时升级 Velocity 端到 3.0.0；
- 配置结构基本保留，`mode`、`join`、`quit`、`titles`、`sounds` 都可继续使用；
- 旧 2.0.0 的 `target` 产物和测试类不要混用。
