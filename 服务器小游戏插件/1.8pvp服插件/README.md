# 1.8pvp服插件

跑在 **PaperSpigot 1.8.8** 服务端上的插件。和 `服务器小游戏插件/` 里那套 Paper 26.2 的 Maven 模块
不是同一套东西：这里的项目都是**纯 javac 编译**，不入 Maven 反应堆，CI 也不会构建它们。

| 目录 | 插件 | 产物 |
| --- | --- | --- |
| `Bridge/` | 战桥 The Bridge（`/bridge`，练习房间 + 计时） | `Bridge-1.0.0.jar` |
| `NpcMenu/` | NPC 菜单（纯发包 NPC，右键执行指令） | `NpcMenu-1.0.0.jar` |
| `JoinQuitDisplay/` | 进服/退服播报（1.8.8 版） | `JoinQuitDisplay-1.8.8-3.0.0.jar` |

## Bridge / NpcMenu

`build.py` 会自己找 1.8.8 服务端 jar 当 classpath；本仓库里没有 `../Plugin_Bedwars/`，
所以要用 `SPIGOT_JAR` 显式指定：

```powershell
cd Bridge
$env:SPIGOT_JAR = 'C:\path\to\paper-1.8.8-445.jar'
python build.py        # 输出 build\Bridge-1.0.0.jar
```

目标字节码是 Java 8（`-source 8 -target 8`），1.8.8 服务端一般跑在 Java 8 上。

## JoinQuitDisplay（1.8.8 版）

Maven 工程，编译依赖 `spigot-api:1.8.8-R0.1-SNAPSHOT`（BuildTools 装进本地 `.m2`）：

```bash
cd JoinQuitDisplay && mvn -B package
```

> 26.2 版的进服播报在 `服务器小游戏插件/JoinQuitDisplay-26.2/`，不是这里这个。
