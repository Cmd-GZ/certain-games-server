# JoinQuitBroadcast（Paper 26.2 单端旧版）

Paper 26.2（Java 25）单服进退服聊天播报插件（`v1.2.0`），编译期依赖 `PlayerTitles`（运行时 `softdepend: [PlayerTitles]`），无命令。

> ⚠️ **注意区分与选型**：
> - **交付服当前使用的是 [`JoinQuitDisplay-26.2`](../服务器小游戏插件/JoinQuitDisplay-26.2/README.md)（配合 [`velocity代理插件/JoinQuitBroadcast-Velocity`](../velocity代理插件/JoinQuitBroadcast-Velocity/README.md)）**，本模块已不在交付服中部署；
> - 不要与 Velocity 代理端插件 `velocity代理插件/JoinQuitBroadcast-Velocity/` 混淆。

## 功能

- 监听本服玩家进出事件，按 `config.yml` 中的 `join.message` / `quit.message` 广播（支持 `&` 颜色、`&#RRGGBB` 十六进制颜色及 `%player%`、`%online%`、`%title%` 占位符）；
- 若安装了 `PlayerTitles`，自动通过 `TitleHook` 附加玩家当前头衔；
- 支持跳过 `HubNPC` 跨服切换造成的退出播报。

## 构建

```bash
# 先 install PlayerTitles，再打包
mvn -B -f PlayerTitles/pom.xml clean install -DskipTests
mvn -B -f JoinQuitBroadcast/pom.xml clean package -DskipTests
```
