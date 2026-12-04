# velocity代理插件

跑在 **Velocity 代理端**的插件。它们不进 Paper 子服，jar 直接丢进 Velocity 的 `plugins/`。
和 Paper 26.2 那套 Maven 合集（`服务器小游戏插件/`）分开放，避免混淆。

| 目录 | 说明 | 构建 |
| --- | --- | --- |
| `gtmctab/` | 跨服 TAB 列表互通，并把整个 Velocity 的在线人数通过插件通道 `gtmctab:online` 广播给子服 | 纯 javac，无 pom（见各目录 README） |
| `velocity-fallback/` | 多地址故障切换：直连地址挂了自动切内网穿透地址，玩家不掉线 | Maven（`pom.xml`） |
| `JoinQuitBroadcast-Velocity/` | Velocity 版进服/退服播报，监听 `PostLoginEvent` 等，通过 `jqdisplay:event` 通道通知子服 | Maven（`pom.xml`） |

## 构建

```bash
cd velocity-fallback && mvn -B package
cd JoinQuitBroadcast-Velocity && mvn -B package
```

`gtmctab` 没有 Maven 工程，构建方式见 `gtmctab/README.md`。

## 注意

仓库根目录的 `JoinQuitBroadcast/` 是 **Paper 26.2 版**（`com.example.joinquit`，依赖 PlayerTitles），
和这里的 `JoinQuitBroadcast-Velocity/` 是**两个不同程序**，名字一样而已，别混装。
