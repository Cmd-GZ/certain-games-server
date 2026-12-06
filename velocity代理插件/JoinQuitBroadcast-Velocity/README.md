# JoinQuitBroadcast (Velocity)

从 **3.0.0** 开始，这个插件只做一件事：检测玩家在全网范围内的加入/退出，并把
“谁加入 / 谁退出”以插件消息发给所有后端。消息长什么样、要不要显示称号、是否屏蔽
Paper 原生的加入/退出提示，全部由 Paper 端插件
[JoinQuitDisplay（26.2）](../../服务器小游戏插件/JoinQuitDisplay-26.2/README.md) /
[JoinQuitDisplay（1.8.8）](../../服务器小游戏插件/1.8pvp服插件/JoinQuitDisplay/README.md) 决定。

Velocity 端不再需要 `config.yml`，也不再缓存称号或等待后端回包；改文案只需要改
Paper 配置并 `/jqdisplay reload`，不用重启代理。

**3.1.0 的时序修复**：1.20.2+ 的客户端在 JoinGame 之后还要经过 configuration 阶段，
这个阶段里 proxy 转发的 custom payload 不会交给后端插件。3.0.0 在
`ServerConnectedEvent` 里就发 `JOIN`，消息落在这个阶段被丢掉，26.2 后端于是回退到
本地兜底，`%online%` 显示成本服人数。3.1.0 改为在 `ServerPostConnectEvent`（玩家已进入
play 阶段）发送，1.8.8（没有 configuration 阶段）上的行为不变。

## 兼容性

| 项目 | 版本 |
| --- | --- |
| Velocity | 3.5+ / 4.x |
| Java | 17+ |
| Paper 后端 | 26.2 + JoinQuitDisplay 3.1.0 / 1.8.8 + JoinQuitDisplay 3.0.0 |
| 插件版本 | 3.1.0 |

> **重要：通道变更**
>
> 3.0.0 使用 `jqdisplay:event`（15 字符）。Minecraft 1.8.8 的自定义 payload 通道名
> 最多 20 字符，旧的 `joinquitbroadcast:event`（23 字符）在 1.8.8 后端上会被拒绝。
> 因此 Paper 端必须同时使用 **JoinQuitDisplay 3.0.0**，两边通道名必须一致。

## 架构

```text
Velocity: JoinQuitBroadcast 3.1.0
    │  检测首次加入 / 最终退出
    │  jqdisplay:event（二进制）
    ├──────────────► Paper 后端 A: JoinQuitDisplay
    ├──────────────► Paper 后端 B: JoinQuitDisplay
    └──────────────► Paper 后端 C: JoinQuitDisplay
                          │
                          └─ 渲染消息 + 解析权限称号 + 广播给本服玩家
```

代理把同一个事件发给**所有**后端，因此每个后端只需要把消息发给自己服上的玩家，
不会出现跨服重复。玩家在哪个服，就看到哪个服的本地广播。

## 行为

- **加入**：玩家第一次成功连接到代理下的任意后端、并且已经进入 play 阶段
  （`ServerPostConnectEvent`）时，发送一次 `JOIN`。1.8.8 上该事件紧随连接完成触发，
  效果与“进服即播报”相同；26.2 上会等 configuration 阶段结束，保证消息能被后端收到。
- **退出**：玩家断开与代理的连接时，发送一次 `QUIT`。
- **转服**：`/server` 从 A 服切到 B 服时，`ServerConnectedEvent` 带有 previous server，
  代理先记下待播报的 `SWITCH`，等 `ServerPostConnectEvent` 再发出；Paper 端收到后取消
  本地延迟兜底，不会显示加入/退出消息。若玩家在播报前再次转服，待播报的类型不会丢失。
- **在线人数**：事件里携带代理的全网在线人数。加入时包含刚进来的玩家，退出时不再包含
  离开的玩家。Paper 端只负责把 `%online%` 填进文案。
- **登录失败/未进服就断开**：不会产生退出事件。
- 退出事件只对已经成功播报过加入的玩家发送；重复的 `DisconnectEvent` 会被忽略。

## 安装

### 1. Velocity 代理

1. 把 `JoinQuitBroadcast-3.1.0.jar` 放进 Velocity 的 `plugins/` 目录（先删掉旧的
   `JoinQuitBroadcast-3.0.0.jar`）。
2. 重启代理。

要求：Velocity 3.5+ / 4.x，Java 17+。

3.0.0 起不再生成 `plugins/joinquitbroadcast/config.yml`。从 1.x 升级时，旧的
`config.yml` 可以删除；代理端不再读取它。

### 2. 每个 Paper 后端

把对应版本的 `JoinQuitDisplay` 放进**每个** Paper 后端的 `plugins/` 目录并重启
（1.8.8 用 `JoinQuitDisplay-1.8.8-3.0.0.jar`，26.2 用 `JoinQuitDisplay-26.2-3.1.0.jar`）。
没有安装这个插件的后端收不到显示效果（代理会尝试发送，但后端不会处理）。

称号由 Paper 端解析，代理端不需要任何称号配置：1.8.8 端按 `titles.entries` 权限规则；
26.2 端装了 PlayerTitles 时优先使用玩家装备的称号，否则同样回退到权限规则。详见
[26.2 README](../../服务器小游戏插件/JoinQuitDisplay-26.2/README.md) 和 [1.8.8 README](../../服务器小游戏插件/1.8pvp服插件/JoinQuitDisplay/README.md)。

## 消息协议

通道：`jqdisplay:event`，方向为 代理 → 后端。所有字段使用大端序，与
`DataInputStream` / `DataOutputStream` 一致：

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| protocol | `byte` | 协议版本，当前为 `1` |
| type | `byte` | `1` = 加入，`2` = 退出，`3` = 转服控制（不显示，只取消本地兜底） |
| uuidMost | `long` | 玩家 UUID 的高 64 位 |
| uuidLeast | `long` | 玩家 UUID 的低 64 位 |
| name | `UTF` | 玩家名（`writeUTF`，最长 64 字符） |
| online | `int` | 代理全网在线人数，已保证 ≥ 0 |

Paper 端解码失败（版本不符、类型未知、数据截断、名字为空或过长等）会忽略该事件，
并且只记录一次警告，避免刷屏。

## 构建

有 Maven 时：

```bash
cd velocity代理插件/JoinQuitBroadcast-Velocity
mvn clean package
```

产物：`target/JoinQuitBroadcast-<version>.jar`（当前为 `JoinQuitBroadcast-3.1.0.jar`）。

当前机器没有 Maven 时，可以用本地仓库手工编译。Velocity 3.5.1 API 需要 Adventure
4.26.1、Guava、Guice 和 slf4j；至少需要下面这些 jar：

```powershell
javac --release 17 -encoding UTF-8 -proc:none `
  -cp "..\.m2repo\com\velocitypowered\velocity-api\3.5.1\velocity-api-3.5.1.jar;..\.m2repo\net\kyori\adventure-api\4.26.1\adventure-api-4.26.1.jar;..\.m2repo\net\kyori\adventure-key\4.26.1\adventure-key-4.26.1.jar;..\.m2repo\org\slf4j\slf4j-api\2.0.17\slf4j-api-2.0.17.jar;..\.m2repo\com\google\inject\guice\7.0.0\guice-7.0.0.jar" `
  -d target\classes src\main\java\dev\lead\joinquitbroadcast\*.java
```

然后把 `src\main\resources\velocity-plugin.json` 复制进 `target\classes`，再
`jar cf target\JoinQuitBroadcast-3.1.0.jar -C target\classes .`。

注意：手写命令里的 `*.java` 在 PowerShell 下不会自动展开给 `javac`；如果报错，请用
`Get-ChildItem` 生成 `@argfile`，或逐个列出源文件。

### 单元检查（无 JUnit）

`src\test\java\dev\lead\joinquitbroadcast\JoinQuitNotifierTest.java` 用动态代理模拟
Velocity API，检查配置阶段不发送、`ServerPostConnectEvent` 后每后端发一条、转服只发
`SWITCH`、退出人数、重复后连接只发一次等 16 项。编译运行示例：

```powershell
javac --release 17 -encoding UTF-8 -proc:none `
  -cp "target\classes;..\.m2repo\com\velocitypowered\velocity-api\3.5.1\velocity-api-3.5.1.jar;..\.m2repo\net\kyori\adventure-api\4.26.1\adventure-api-4.26.1.jar;..\.m2repo\net\kyori\adventure-key\4.26.1\adventure-key-4.26.1.jar;..\.m2repo\org\slf4j\slf4j-api\2.0.17\slf4j-api-2.0.17.jar;..\.m2repo\com\google\guava\guava\25.1-jre\guava-25.1-jre.jar;..\.m2repo\net\kyori\examination-api\1.3.0\examination-api-1.3.0.jar" `
  -d target\test-classes src\test\java\dev\lead\joinquitbroadcast\JoinQuitNotifierTest.java
java -cp "target\test-classes;target\classes;<同上依赖>" dev.lead.joinquitbroadcast.JoinQuitNotifierTest
```

## 排查

1. 确认代理控制台没有类似
   `Server <name> did not accept the JOIN event for <player> ... (is JoinQuitDisplay installed and enabled?)`
   的警告。出现这条通常说明该后端没装 `JoinQuitDisplay`，或者插件启动失败。
2. 在 Paper 后端执行 `/jqdisplay status`，确认 `通道: jqdisplay:event`、
   `通道注册: on`、`加入播报` / `退出播报` 为 on。
3. 用 `/jqdisplay test join` 或 `/jqdisplay test quit` 在本服模拟一条消息，验证文案和称号。
4. 如果只有部分后端能看到消息，检查是不是只给部分后端装了 `JoinQuitDisplay`。
5. 如果原生消息和插件消息同时出现，检查 Paper 配置的 `suppress-native-messages` 是否为
   `true`。
6. 如果代理与后端通道名不一致，后端会收不到事件；两边都必须是 `jqdisplay:event`。
7. 26.2 上 `%online%` 显示成本服人数、1.8.8 正常：先确认代理端是 3.1.0。代理端 3.0.0
   会在 configuration 阶段发 `JOIN` 被客户端丢弃，后端只能回退本地兜底（本服人数）。
   代理日志里通常没有报错，只有 `/jqdisplay status` 能看到版本。

## 更新日志

### 3.1.0

- `JOIN` / `SWITCH` 改在 `ServerPostConnectEvent`（play 阶段）发送，修掉 1.20.2+ 后端
  （含 26.2）在 configuration 阶段丢消息、导致 `%online%` 显示成本服人数的问题。
- 协议、通道、配置、命令均无变化，可直接替换 3.0.0 的 jar 升级；Paper 端不用动。

### 3.0.0

- 通道改为 `jqdisplay:event`（15 字符），兼容 1.8.8 的 20 字符通道上限。
- 代理端不再生成 `config.yml`，显示配置全部移到 Paper 端。

## 兼容性与限制

- 代理与后端之间使用 Minecraft 插件消息；后端必须注册 `jqdisplay:event` 入站通道。
  `JoinQuitDisplay` 会自动注册。
- 所有需要显示消息的后端都要安装 `JoinQuitDisplay`。只装 Velocity 端不会显示任何消息。
- 第三方转服方式如果让客户端断开再重连，代理无法把它和真实退出/加入区分开，仍会播报。
- 本插件不包含任何显示配置；`join.message` / `quit.message` / `titles` 等都在 Paper 端。
- 3.1.0 / 3.0.0 与 2.0.0 的 `joinquitbroadcast:event` 通道不兼容，必须同时升级 Paper 端。
- 1.8.8 不支持 RGB hex 颜色，Paper 端只接受经典 `&` 代码。
