# Velocity Fallback

一个 Velocity 代理插件：为每个逻辑服务器配置「内网直连地址 + 内网穿透地址」，优先走直连，直连不可用时自动切到穿透地址。

玩家在 Velocity 中仍然只看到 `velocity.toml` 里配置的两个逻辑服务器（例如 `lobby`、`minigame`），看不到 `__fallback` 备用服务器，也看不到备用 IP。

## 工作原理

1. `velocity.toml [servers]` 中只写两个逻辑服务器，地址填**内网直连地址**。
2. 插件配置中为每个逻辑服务器写一个 `fallback-address`，填**内网穿透地址**。
3. 插件用 `createRawRegisteredServer` 创建隐藏的备用服务器 `<name>__fallback`。它不会进入 Velocity 的全局服务器注册表，所以：
   - `/server` 补全看不到它；
   - 现代客户端的 Brigadier 补全看不到它；
   - 1.12.2 及以下客户端的 `TabCompleteEvent` 也会被插件过滤。
4. 插件后台定时对直连地址做 TCP 连接探测，并缓存健康状态：
   - 直连健康：新连接走直连；
   - 直连不健康：`ServerPreConnectEvent` 把目标改成隐藏备用服务器；
   - 首次登录时，`PlayerChooseInitialServerEvent` 会根据缓存/一次快速探测选择直连或备用；
   - 直连连接过程中失败（没有 kick reason）：`KickedFromServerEvent` 把玩家重定向到备用地址，不会直接踢出。
5. 后端主动踢人（有 kick reason，例如白名单、登录验证失败）不会触发备用切换，避免把本该被拒绝的玩家送进备用线路。

## 环境要求

- Velocity 3.5+ / 4.x（本插件使用 Velocity API `3.5.1` 构建，已在 Velocity 4.3.1 上验证；Java 17+）。
- 两个后端服务器各自有两个可达地址，且两个地址指向**同一个后端实例**（同一份世界/玩家数据）。不要把两个独立服务器当成主备，否则切换后玩家数据不连续。
- 代理主机能访问直连地址；直连不可达时，代理主机能访问穿透地址。

> **不要填代理入口**：`fallback-address` 必须是后端服务器的另一个可达地址。不要把玩家入口或代理自身地址（例如 `10.204.2.28:25560`）填进来，否则直连失败时 Velocity 可能连回自己，形成回环。若后端与 Velocity 同机，直连填 `127.0.0.1:端口`，备用地址可填同机 LAN 地址或真实的后端穿透地址。

## 安装

1. 构建或拿到 `velocity-fallback-1.0.0.jar`。
2. 把 jar 放进 Velocity 的 `plugins/` 目录。
3. 启动一次 Velocity。插件会生成：
   ```
   plugins/velocityfallback/config.toml
   ```
4. 停止 Velocity，编辑 `velocity.toml` 和 `plugins/velocityfallback/config.toml`（见下），然后重新启动。
5. 控制台应出现类似日志：
   ```
   [velocityfallback]: Route lobby: direct 10.0.0.11:25565 -> hidden fallback frp.example.com:25566
   [velocityfallback]: Route minigame: direct 10.0.0.12:25565 -> hidden fallback frp.example.com:25567
   [velocityfallback]: Velocity Fallback enabled for 2 route(s)
   ```

## 配置示例

项目根目录还提供了 [`config.example.toml`](config.example.toml)，可以直接复制为
`plugins/velocityfallback/config.toml` 后替换示例地址。

### 1. `velocity.toml`

只保留两个逻辑服务器，地址填内网直连地址：

```toml
[servers]
lobby = "10.0.0.11:25565"
minigame = "10.0.0.12:25565"

# 登录时先尝试的顺序；按你的实际情况调整
try = [
    "lobby"
]
```

注意：

- 服务器名必须和插件配置里的 `[servers.<name>]` 完全一致。
- 如果 `[forced-hosts]` 里还引用已经删除的服务器名，Velocity 会拒绝启动；请一并清理。
- 不要在 `velocity.toml` 里再写 `lobby__fallback`、`minigame__fallback` 之类的条目。

### 2. `plugins/velocityfallback/config.toml`

```toml
enabled = true

# 多久探测一次直连地址（毫秒）
health-check-interval-millis = 3000

# 单次 TCP 连接探测超时（毫秒）
probe-timeout-millis = 800

# 连续多少次探测失败后，认为直连不可用
failure-threshold = 2

# 连续多少次探测成功后，认为直连恢复
recovery-threshold = 1

[servers.lobby]
fallback-address = "frp.example.com:25566"

[servers.minigame]
fallback-address = "frp.example.com:25567"
```

字段说明：

| 字段 | 说明 |
| --- | --- |
| `enabled` | `false` 时插件不接管任何连接，只保留日志。 |
| `health-check-interval-millis` | 直连 TCP 探测间隔，最小 500。 |
| `probe-timeout-millis` | 单次 TCP 连接超时，100–30000。 |
| `failure-threshold` | 连续失败多少次判定直连故障，最小 1。 |
| `recovery-threshold` | 连续成功多少次判定直连恢复，最小 1。 |
| `fallback-address` | 该逻辑服务器对应的内网穿透地址，必须与直连地址不同。 |

IPv6 写法：`[2001:db8::10]:25565`。

## 推荐入口方案（默认）

校园网经过 NAT 后，FRP 只能看到**公网出口 IP**，看不到 `10.202.8.x` 这种内网地址。因此服务端无法可靠判断“这个 FRP 玩家是不是在校园网内”，基于 IP 的自动跳转会产生误判，而且 `transfer` 只支持 1.20.5+ 客户端。

推荐使用两个入口，让玩家按所在网络选择：

| 使用场景 | 地址 |
| --- | --- |
| 外网玩家 | `xyx.gtmc.top`（SRV → FRP） |
| 校园网/VPN 玩家 | `direct.xyx.gtmc.top`（DNS → `10.204.2.28:25560`） |
| 没有 DNS 记录时 | `10.204.2.28:25560` |

校园入口的 DNS 记录示例：

```text
direct.xyx.gtmc.top            A     10.204.2.28
_minecraft._tcp.direct.xyx.gtmc.top  SRV  0 5 25560 direct.xyx.gtmc.top
```

外网入口保持现有的 SRV：

```text
_minecraft._tcp.xyx.gtmc.top   SRV   0 5 54881 frp-pen.com
```

这样：

- 校园玩家只需要填 `direct.xyx.gtmc.top`，支持 1.8/1.12.2/1.20.5+ 所有客户端；
- 外网玩家仍然填 `xyx.gtmc.top`；
- 不需要 `transfer`，不会误判，也不会把外网玩家送到不可达的内网地址。

> 不要给 `xyx.gtmc.top` 本身加 `10.204.2.28` 的 A 记录：外网客户端在 SRV 失败时可能回退到 A 记录，从而连到不可达的内网 IP。请使用独立的 `direct.xyx.gtmc.top`。

## 实验性：按真实 IP 自动分流（默认关闭）

只有在你能拿到校园网的**公网出口 CIDR**，并接受误判风险时，才启用这一节。`campus-cidrs` 必须填公网出口网段，不能填 `10.202.8.0/21`；内网网段不会出现在 FRP 的源 IP 里。

```toml
[ip-routing]
enabled = false

# 只在这个后端上触发；避免把 pvp 玩家转到默认的 minigame
server = "minigame"

# 校园网玩家重连到这里（直连入口，不是后端地址）
direct-address = "10.204.2.28:25560"

# 校园网公网出口 CIDR（示例为文档保留网段，不要照抄）
campus-cidrs = ["198.51.100.0/24"]

# 同一个玩家两次 transfer 的最小间隔，防止失败后反复跳转
cooldown-seconds = 120

# 已经用这些主机名/IP 进来的玩家不再跳转（防止自己 transfer 给自己）
direct-hosts = ["10.204.2.28"]
```

行为：

1. 玩家第一次仍然从 FRP 进入 Velocity。
2. 玩家进入 `server` 指定的后端后，插件检查 FRP 看到的公网 IP 是否落在 `campus-cidrs`。
3. 命中且客户端协议 >= 1.20.5 时，插件发送 `transfer` 包，让客户端重连 `direct-address`。
4. 外网 IP、1.8 等不支持 transfer 的客户端、以及从直连入口进来的玩家都不会被跳转。

> `transfer` 包只有 Minecraft 1.20.5+ 客户端支持。1.8/1.12.2 等旧客户端只能继续走 FRP，不能自动切直连。
>
> 如果 Velocity 开了 `haproxy-protocol = true`，直连入口和 FRP 入口都必须发送 PROXY 头；否则客户端会在登录阶段超时。

## 行为细节

### 新玩家登录

- 如果直连缓存健康，走直连。
- 如果直连缓存不健康，直接走隐藏备用地址。
- 如果缓存已过期，插件会做一次有超时的快速 TCP 探测，再决定；探测不会阻塞 Velocity 的事件线程。
- 如果直连实际连接失败，`KickedFromServerEvent` 会兜底重定向到备用地址。
- 如果启用了实验性的 `[ip-routing]`，命中公网出口 CIDR 的玩家从 FRP 进入后还会被 `transfer` 到直连入口；详见上一节。

### `/server minigame` 切换

- 直连健康：切换到直连。
- 直连不健康：`ServerPreConnectEvent` 把目标改成隐藏备用地址。
- 切换过程中直连失败：`KickedFromServerEvent` 重定向到备用地址。

### 直连恢复

后台探测连续成功达到 `recovery-threshold` 后，新连接重新走直连。已经在线上的玩家不会被强制迁移。

### 什么时候不会切备用

- 后端返回了 kick reason（白名单、封禁、登录验证失败等）。
- 目标不是本插件配置中管理的逻辑服务器。
- 其他插件已经明确 deny 或改到了别的目标，`ServerPreConnectEvent` 会尊重该结果。

### 备用也失败

如果直连和备用都不可达，玩家最终会被 Velocity 断开。这是预期行为；请检查两条线路和后端进程。

## 可见性说明

插件没有把备用服务器注册进 Velocity，因此：

- `proxy.getAllServers()` 只包含 `velocity.toml` 里的两个逻辑服务器；
- `/server` 只显示这两个名字；
- 备用名 `<name>__fallback` 不会出现在补全中；
- 备用 IP 不会出现在服务器列表中。

注意：插件日志会打印真实地址，便于排查；如果日志对玩家可见，请自行控制日志访问权限。

## 构建

需要 JDK 17+、Maven 3.9+：

```bash
mvn clean package
```

生成：

```
target/velocity-fallback-1.0.0.jar
```

`pom.xml` 已配置 PaperMC 仓库和 `velocity-api:3.5.1`（`provided`）。`tomlj` 会被 shade 并重定位，服务器不需要额外安装依赖。

## 故障排查

**插件没有加载**

- 确认 jar 在 `plugins/` 下；
- 控制台应出现 `Loaded plugin velocityfallback 1.0.0 by lead`；
- 检查 `velocity-plugin.json` 中的 `main` 是否为 `dev.lead.velocityfallback.VelocityFallbackPlugin`（构建产物已包含）。

**提示 `No [servers.*] routes are configured`**

- `config.toml` 里还没有任何 `[servers.<name>]`；
- 添加后重启 Velocity。

**提示 `does not exist in velocity.toml [servers]`**

- `config.toml` 的 `<name>` 与 `velocity.toml` 的服务器名大小写/拼写不一致。

**一直走直连，直连坏了也不切**

- 检查直连地址是否真的从代理主机不可达；
- 看日志里的 `Direct route ... is unavailable`；
- 可把 `failure-threshold` 调成 `1`，让第一次失败就切换；
- TCP 端口开着但 Minecraft 服务未就绪时，健康检查会认为“健康”；此时依赖实际连接失败后的 `KickedFromServerEvent` 兜底。

**一直走备用**

- 直连探测失败，检查防火墙、端口、绑定地址；
- 确认 `velocity.toml` 里填的是直连地址，而不是穿透地址。

**玩家切到备用后被踢**

- 确认备用地址指向同一个后端实例；
- 确认两条线路的 `player-info-forwarding-mode`、`online-mode`、后端白名单配置一致；
- 查看后端日志和 Velocity 的 kick reason。

**校园网玩家没有自动跳到直连**

- 客户端必须为 Minecraft 1.20.5+；1.8/1.12.2 不支持 `transfer`；
- 检查日志是否有 `Transferring campus player ...` 和 `IP routing enabled`；
- 检查玩家真实 IP 是否在 `campus-cidrs` 中（FRP 必须开启 Proxy Protocol v2，否则 Velocity 看到的是 FRP 主机 IP）；
- 检查 `direct-address` 是否可从校园网访问，以及直连入口是否也发送 PROXY 头；
- 如果玩家已经用 `direct-hosts` 中的地址进入，插件会跳过，避免循环。

**玩家能看到备用名**

- 确认使用的是本插件构建的 jar；
- 备用服务器是 raw server，不会注册进全局表；
- 如果安装了其他会遍历/注册服务器的插件，请检查它是否把备用名暴露出来。

## 限制

- 只做 TCP 可达性探测，不做完整的 Minecraft 握手/登录探测；端口开放即视为健康。
- 不做配置热重载；修改 `config.toml` 后重启 Velocity。
- 不迁移玩家状态；主备地址必须指向同一个后端实例。
- `[ip-routing]` 的自动跳转依赖客户端支持 `transfer`（Minecraft 1.20.5+）；旧客户端只能留在 FRP。
- 自动跳转一定发生在第一次 FRP 登录之后，无法让客户端在第一次连接前就选直连。
- 只管理配置中声明的逻辑服务器，其他服务器不受影响。
- 没有内置 `/velocityfallback` 命令；日常运维看控制台日志即可。
