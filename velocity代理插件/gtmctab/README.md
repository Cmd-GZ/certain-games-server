# GtmcTab

Velocity 代理端插件：让每个玩家在自己子服的 TAB 列表里**额外看到其它子服的在线玩家**，
并把整个 Velocity 的在线人数广播给子服（供后端在自己的 tab 头部/底部显示全服人数）。

- 插件 id / 版本 / 主类：`gtmctab` / `1.1.0` / `com.gtmc.tabsync.GtmcTab`
- 只依赖 Velocity 公开 API（`Player#getTabList()`、`TabListEntry#builder()`），
  编码由 Velocity 按客户端协议版本处理，1.8 ~ 26.x 都能用
- 配置解析自带 `TinyYaml`，不碰 Velocity 内置的 snakeyaml，避免类加载器隔离报 `NoClassDefFoundError`

## 配置

`plugins/gtmctab/config.yml`，改完执行 `/gtmctab reload` 立即生效，不用重启 Velocity。

| 键 | 说明 |
| --- | --- |
| `enabled` | 是否启用跨服 TAB 同步 |
| `refresh-interval-ms` | 跨服名单对账间隔，默认 2000 |
| `post-login-delay-ms` / `post-connect-delay-ms` / `disconnect-delay-ms` | 登录/切服/退出后延迟多久再对账一次 |
| `name-color` | 跨服玩家在 TAB 里的名字颜色（颜色名或 `#RRGGBB`） |
| `server-labels` | 每个子服的前缀标签，`[标签] 玩家名`；没列出的子服走 `default`，`{server}` 显示子服原名 |
| `online-broadcast.enabled` | 是否向子服广播全网在线人数 |
| `online-broadcast.channel` | 插件通道名，默认 `gtmctab:online`（改这里要同步改 HubCore 的 `tab.network-channel`） |
| `online-broadcast.interval-ms` | 广播间隔，默认 1000 |
| `online-broadcast.include-max` | 是否在在线人数后再跟一个 4 字节上限人数（`velocity.toml` 的 `show-max-players`） |

## 与子服的协议

插件通道 `gtmctab:online`，负载为大端（big-endian）：

```text
[int32 online]            全网在线人数
[int32 max]               仅当 include-max=true 时追加
```

后端消费方是 `HubCore` 1.3.7 起的 `HubManager#acceptNetworkOnline`（把 tab 里的"本服在线/上限"
换成全网数字，`tab.network-timeout-ms` 内没收到新包就回退本服数字）。

> 注意：本仓库里的 `服务器小游戏插件/HubCore`（当前 `1.35.1`）尚未包含这段 `gtmctab:online` 消费逻辑，
> 仅跨服 TAB 名单同步可直接在 Velocity 侧独立生效；若需后端显示全网在线人数，需在 `HubCore` 补齐该通道监听。

## 构建

这个目录只有源码，没有 Maven 工程。编译方式（和本地一致）：

```bash
# 以 velocity-api 3.x 同时作为 classpath 和注解处理器，
# 注解处理器会生成 velocity-plugin.json
javac -proc:full -cp velocity-api-3.x.jar -d out $(find src -name '*.java')
jar --create --file GtmcTab-1.1.0.jar -C out .
```

生成的 `velocity-plugin.json` 内容：

```json
{"id":"gtmctab","name":"GtmcTab","version":"1.1.0","description":"TAB 列表跨服互通，并向子服广播全网在线人数（带配置文件）","authors":["GTMC"],"dependencies":[],"provides":[],"main":"com.gtmc.tabsync.GtmcTab"}
```

`config.yml` 放在仓库里只是模板，实际生效的是 Velocity 的 `plugins/gtmctab/config.yml`。
