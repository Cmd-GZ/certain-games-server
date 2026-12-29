#!/usr/bin/env python3
"""**事件桥接体检**：核对游戏会话及其辅助类通过 instanceof 或 switch 处理的事件。

为什么需要：
    重构把各游戏的监听器搬进了 `GameSession#onGameEvent`（I3：游戏侧 0 个 @EventHandler），
    但"搬进去"只是第一步 —— 事件还得由框架（`RegionEvents` / `SessionEvents`）**派发**过来。
    2026-11-07 体检发现：游戏侧处理 51 种事件，框架只桥接 31 种，**26 种永远收不到**
    （捡箭、切换副手、潜行/疾跑、死亡后的游戏模式切换、盔甲架交互、聊天猜词……），
    玩家侧就是"机制莫名其妙丢了"。

用法：
    python3 tools/check-event-bridge.py [--verbose]
    退出码 0 = 全部有派发；1 = 有游戏写在等一个永远不会来的事件。
"""
import glob
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PLUG = os.path.join(ROOT, "服务器小游戏插件")
FRAMEWORK = [
    os.path.join(PLUG, "MiniGameLib/src/main/java/com/hub/session/RegionEvents.java"),
    os.path.join(PLUG, "MiniGameLib/src/main/java/com/hub/session/SessionEvents.java"),
    os.path.join(PLUG, "MiniGameLib/src/main/java/com/hub/session/ObservedActions.java"),
]

# 这些子事件沿用父类的 HandlerList，桥接收到的是同一个实例。
KNOWN_SUBTYPES = {
    "EntityDamageByEntityEvent": "EntityDamageEvent",
    "HangingBreakByEntityEvent": "HangingBreakEvent",
    "CraftItemEvent": "InventoryClickEvent",
    "CreatureSpawnEvent": "EntitySpawnEvent",
    "PlayerInteractAtEntityEvent": "PlayerInteractEntityEvent",
    "PlayerPickBlockEvent": "PlayerPickItemEvent",
    "PlayerPickEntityEvent": "PlayerPickItemEvent",
}


def handled_events():
    """扫描有会话的模块，包括受会话委托的商店、场地、道具和词条处理。"""
    out = {}
    listeners = []
    pattern = re.compile(r"\b(?:case|instanceof)\s+(?:[\w.]+\.)?([A-Z][\w]*Event)\b")
    modules = [(os.path.basename(path), path) for path in glob.glob(os.path.join(PLUG, "*"))]
    # HTF 是独立 Gradle 子仓库，使用同一套会话与事件桥接。
    modules.append(("HoldTheFort", os.path.join(ROOT, "paper-hold-the-fort")))
    for game, module in modules:
        directory = os.path.join(module, "src/main/java")
        if not os.path.isdir(directory):
            continue
        if game == "MiniGameLib":
            continue
        session = False
        events = set()
        module_listeners = []
        for path in glob.glob(os.path.join(directory, "**/*.java"), recursive=True):
            with open(path, encoding="utf-8") as fh:
                src = re.sub(r"/\*.*?\*/|//[^\n]*", "", fh.read(), flags=re.S)
            if re.search(r"\bextends\s+(?:[\w.]+\.)?GameSession\b", src):
                session = True
            if re.search(r"@(?:org\.bukkit\.event\.)?EventHandler\b", src):
                if game in {"ArcadeParty", "Quark"}:
                    continue  # 两个登记在册的监听器例外不走通用事件桥。
                module_listeners.append(os.path.relpath(path, PLUG))
            events.update(pattern.findall(src))
        if session:
            listeners.extend(module_listeners)
            for name in events:
                out.setdefault(name, set()).add(game)
    return out, listeners


def bridged_events():
    """框架 @EventHandler 方法参数里出现过的事件类名。"""
    out = set()
    for path in FRAMEWORK:
        with open(path, encoding="utf-8") as fh:
            src = fh.read()
        for m in re.finditer(r"@EventHandler[^\n]*\n\s*public void \w+\(\s*([A-Za-z0-9_.]+)\s+\w+", src):
            out.add(m.group(1).split(".")[-1])
    return out


def main():
    verbose = "--verbose" in sys.argv
    handled, listeners = handled_events()
    bridged = bridged_events()
    missing = {k: v for k, v in handled.items()
               if k not in bridged and KNOWN_SUBTYPES.get(k) not in bridged}

    print(f"游戏会话处理的事件：{len(handled)} 种")
    print(f"框架桥接的事件：    {len(bridged)} 种")
    if listeners:
        print("\n❌ 游戏会话所在模块违反 I3，不能注册独立事件处理器")
        for path in sorted(listeners):
            print(f"  - {path}")
    if missing:
        print(f"\n❌ 以下 {len(missing)} 种事件**游戏写了但框架不会派发**：")
        for name in sorted(missing):
            print(f"  - {name:<40} 涉及：{', '.join(sorted(missing[name]))}")
        print("\n修法：在 RegionEvents 里加一个 @EventHandler，用 bridgePlayer/bridgeLocation 转发。")
    if missing or listeners:
        return 1
    print("\n✅ 全部有派发（游戏侧写的事件都能收到）")
    if verbose:
        for name in sorted(handled):
            print(f"  {name:<40} {', '.join(sorted(handled[name]))}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
