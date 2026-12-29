#!/usr/bin/env bash
# 离线构建 HTF，完整缓存可直接运行子仓库的 build（含单测）。
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SRC="$ROOT/paper-hold-the-fort"
DEPLOY="$ROOT/.server/deploy/plugins"
export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-25-openjdk}"

dist="$(sed -n 's|^distributionUrl=.*/\(gradle-.*\)-bin.zip$|\1|p' "$SRC/gradle/wrapper/gradle-wrapper.properties")"
if [[ -z "$dist" ]]; then
    echo "无法识别 HTF 声明的 Gradle 版本" >&2
    exit 2
fi

# 显式设置优先。兼容之前使用 .server/gradle-home 的工作区。
GH="${GRADLE_USER_HOME:-$ROOT/.server/htf-gradle-user}"
if [[ -z "${GRADLE_USER_HOME:-}" && ! -d "$GH" && -d "$ROOT/.server/gradle-home" ]]; then
    GH="$ROOT/.server/gradle-home"
fi
GRADLE_BIN=""
for bin in "$GH"/wrapper/dists/"${dist}-bin"/*/"$dist"/bin/gradle \
           "$HOME"/.gradle/wrapper/dists/"${dist}-bin"/*/"$dist"/bin/gradle; do
    if [[ -x "$bin" ]]; then
        GRADLE_BIN="$bin"
        break
    fi
done
if [[ -z "$GRADLE_BIN" ]]; then
    echo "找不到已解包的 $dist，请在 HTF 子仓库运行 GRADLE_USER_HOME='$GH' ./gradlew clean build 准备缓存" >&2
    exit 2
fi

mkdir -p "$GH/caches"
for sub in modules-2 jars-9 build-cache-1 transforms-4; do
    if [[ -d "$HOME/.gradle/caches/$sub" && ! -e "$GH/caches/$sub" ]]; then
        ln -sfn "$HOME/.gradle/caches/$sub" "$GH/caches/$sub"
    fi
done

WORK="$SRC"
task=build
if [[ ! -d "$GH/caches/modules-2/files-2.1/xyz.jpenilla.run-paper" ]]; then
    # 只有编译依赖的旧环境。移除临时副本中用来下载 Paper 的开发任务。
    echo "缺少 run-paper 离线缓存，本次仅编译打包，未运行单测" >&2
    mkdir -p "$ROOT/.server"
    WORK="$(mktemp -d "$ROOT/.server/htf-gradle.XXXXXXXX")"
    trap 'rm -rf -- "$WORK"' EXIT
    cp -R "$SRC"/{src,libs,build.gradle.kts,settings.gradle.kts,gradle.properties} "$WORK/"
    sed -i -e '/^[[:space:]]*id("xyz\.jpenilla\.run-paper") /d' \
           -e '/^[[:space:]]*runServer {/,/^[[:space:]]*}/d' "$WORK/build.gradle.kts"
    task=jar
fi

echo "== 用 $GRADLE_BIN 离线构建 HTF（clean $task） =="
GRADLE_USER_HOME="$GH" "$GRADLE_BIN" --offline --no-daemon --max-workers 4 -p "$WORK" clean "$task"
jars=("$WORK"/build/libs/paper-hold-the-fort-*.jar)
if [[ ${#jars[@]} != 1 || ! -f "${jars[0]}" ]]; then
    echo "期望 HTF 构建产生一个插件 jar" >&2
    exit 2
fi

mkdir -p "$DEPLOY"
cp -- "${jars[0]}" "$DEPLOY/HoldTheFort.jar"
echo "== 构建完成：${jars[0]} → $DEPLOY/HoldTheFort.jar =="
