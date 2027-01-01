#!/usr/bin/env bash
# 框架自检：不需要启动服务器，纯逻辑断言（I5 状态机 / D22 房间上下文与按房间分桶）。
#
# 为什么是 main() 而不是 JUnit：这台机器 Maven 走离线模式，.server/m2repo 里没有 JUnit 的 jar。
# 用 javac + main() 做等价物，失败非零退出，可以进 CI。
#
# 前置：MiniGameLib 已经编过一次（`tools/build.sh` 或 `mvn package`）。
#       本脚本**直接复用** MiniGameLib/target/classes，不重复编译整个框架
#       （那需要 guava / bungee-chat / adventure 一整套依赖，单独拼 classpath 不划算）。
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LIB="$ROOT/服务器小游戏插件/MiniGameLib"
CLASSES="$LIB/target/classes"
OUT="$ROOT/.server/selfcheck-classes"
REPO="$ROOT/.server/m2repo"

if [ ! -d "$CLASSES/com/hub" ]; then
    echo "MiniGameLib 还没编译（$CLASSES 不存在）。先跑：tools/build.sh" >&2
    exit 2
fi

PAPER_VERSION="$(awk '/<artifactId>paper-api<\/artifactId>/ {getline; gsub(/.*<version>|<\/version>.*/, ""); print; exit}' "$LIB/pom.xml")"
PAPER="$REPO/io/papermc/paper/paper-api/$PAPER_VERSION/paper-api-$PAPER_VERSION.jar"
if [ ! -f "$PAPER" ]; then
    echo "找不到 paper-api jar（$REPO/io/papermc/paper/paper-api/）" >&2
    exit 2
fi

# 运行时可能被间接引用到的第三方库（离线仓库里都有）
EXTRA="$(ls "$REPO"/net/kyori/adventure-api/*/adventure-api-*.jar \
             "$REPO"/net/kyori/adventure-text-serializer-legacy/*/adventure-text-serializer-legacy-*.jar \
             "$REPO"/net/kyori/adventure-text-minimessage/*/adventure-text-minimessage-*.jar \
             "$REPO"/net/kyori/adventure-key/*/adventure-key-*.jar \
             "$REPO"/net/kyori/examination-api/*/examination-api-*.jar \
             "$REPO"/net/md-5/bungeecord-chat/*/bungeecord-chat-*.jar \
             "$REPO"/org/yaml/snakeyaml/*/snakeyaml-*.jar \
             "$REPO"/org/jetbrains/annotations/*/annotations-*.jar \
             "$REPO"/com/google/guava/guava/*/guava-*.jar 2>/dev/null | grep -v sources | grep -v javadoc | tr '\n' ':')"
CP="$CLASSES:$PAPER:$EXTRA"

rm -rf "$OUT"
mkdir -p "$OUT"

echo "== 编译自检 =="
if ! find "$LIB/src/test/java" -name '*.java' -print0 | xargs -0 \
     javac -nowarn -encoding UTF-8 -proc:none -cp "$CP" -d "$OUT"; then
    echo "自检编译失败" >&2
    exit 2
fi

echo "== 运行自检 =="
# PlayerStats 离线时固定使用工作目录下的 plugins，必须与运行服隔离。
(cd "$OUT" && java -cp "$OUT:$CP" com.hub.selfcheck.SelfCheck --isolated "$ROOT/服务器小游戏插件")
rc=$?

echo "== 旧版战斗和传统起床 =="
ENGINE="$ROOT/服务器小游戏插件/MiniGameCombat/src"
BED="$ROOT/服务器小游戏插件/ClassicBedWars/src"
if ! javac -nowarn -encoding UTF-8 -proc:none -cp "$CP" -d "$OUT" \
    "$ENGINE/main/java/com/minigamecombat/LegacyDamage.java" \
    "$ENGINE/test/java/com/minigamecombat/LegacyDamageCheck.java" \
    "$BED/main/java/com/classicbedwars/Rules.java" \
    "$BED/test/java/com/classicbedwars/RulesCheck.java"; then
    exit 2
fi
java -cp "$OUT:$CP" com.minigamecombat.LegacyDamageCheck || rc=1
java -cp "$OUT:$CP" com.classicbedwars.RulesCheck "$BED/main/resources/config.yml" || rc=1

echo "== 惊天矿工团 =="
MINE="$ROOT/服务器小游戏插件/BlockedCombat/src"
javac -nowarn -encoding UTF-8 -proc:none -d "$OUT" \
    "$MINE/main/java/com/blockedcombat/MineLayout.java" \
    "$MINE/test/java/com/blockedcombat/MineLayoutCheck.java" || exit 2
java -cp "$OUT" com.blockedcombat.MineLayoutCheck || rc=1

echo "== 末日降临 =="
DISASTER="$ROOT/服务器小游戏插件/Disaster"
javac -nowarn -Xlint:-removal -encoding UTF-8 -proc:none -cp "$CP" -sourcepath "$DISASTER/src/main/java" -d "$OUT" \
    "$DISASTER/src/test/java/com/disaster/vote/DisasterRulesCheck.java" || exit 2
java -cp "$OUT:$CP" com.disaster.vote.DisasterRulesCheck "$DISASTER/src/main/resources" || rc=1

echo "== 冒烟台关服与部署保护 =="
python3 "$ROOT/tools/test_smoke.py" || rc=1

# 【I3】事件桥接体检：游戏侧 instanceof 的事件，框架必须真的派发
# （2026-11-07 那批"机制莫名其妙丢了"的根因：游戏写了处理器，框架根本没派发）
echo
echo "== 事件桥接体检 =="
if ! python3 "$(dirname "$0")/check-event-bridge.py"; then
    echo "❌ 有事件游戏在等、框架不派发"
    rc=1
fi
exit $rc
