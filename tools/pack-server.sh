#!/usr/bin/env bash
# 打包已关服的交付副本，保留模板、游戏配置和快照，并写出 SHA-256 校验文件。
# 用法：tools/pack-server.sh [--server 交付目录] [out.tar.gz]
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SRC=""
if [[ "${1:-}" == "--server" ]]; then
    if (( $# < 2 )); then
        echo "--server 需要交付目录" >&2
        exit 2
    fi
    SRC="$2"
    shift 2
fi
if (( $# > 1 )) || [[ "${1:-}" == -* ]]; then
    echo "用法：tools/pack-server.sh [--server 交付目录] [out.tar.gz]" >&2
    exit 2
fi
if [[ -z "$SRC" ]]; then
    shopt -s nullglob
    candidates=("$ROOT"/.server/run/small_games/*/)
    if (( ${#candidates[@]} != 1 )); then
        echo "请用 --server 指定一个交付目录" >&2
        exit 2
    fi
    SRC="${candidates[0]}"
fi
OUT="${1:-$ROOT/dist/small_games-server-$(date +%Y%m%d-%H%M).tar.gz}"

if [[ ! -f "$SRC/server.jar" || ! -d "$SRC/world" ]]; then
    echo "交付目录需要包含 server.jar 和 world/：$SRC" >&2
    exit 2
fi
SRC="$(realpath -- "$SRC")"
OUT="$(realpath -m -- "$OUT")"
if [[ "$OUT" == "$SRC" || "$OUT" == "$SRC/"* ]]; then
    echo "输出压缩包应放在交付目录外" >&2
    exit 2
fi

# ① 服务器在跑就不要打包（会打出半截世界）
if pgrep -f "server\.jar" >/dev/null 2>&1; then
    echo "有服务器进程在跑（server.jar），先关掉再打包" >&2
    exit 2
fi

# 世界身份随模板保留，锁文件仅从压缩包中排除。
mkdir -p -- "$(dirname -- "$OUT")"
archive_tmp="$(mktemp -- "${OUT}.XXXXXX")"
trap 'rm -f -- "$archive_tmp"' EXIT
tar --create --gzip --file "$archive_tmp" --directory "$SRC" \
    --exclude='session.lock' \
    --exclude='.session.lock' \
    --anchored --no-wildcards-match-slash \
    --exclude='./cache' \
    --exclude='./logs' \
    --exclude='./crash-reports' \
    --exclude='./plugins/.paper-remapped' \
    --exclude='./plugins-pending' \
    --exclude='./plugins-disabled' \
    --exclude='./world/dimensions/minecraft/room_*' \
    --exclude='./smoke-*.log' \
    --exclude='./*.zip' \
    .
mv -- "$archive_tmp" "$OUT"
(
    cd -- "$(dirname -- "$OUT")"
    name="$(basename -- "$OUT")"
    sha256sum -- "$name" > "${name}.sha256"
)

SIZE="$(du -h "$OUT" | cut -f1)"
echo "== 打包完成：$OUT（$SIZE） =="
echo "校验文件：$OUT.sha256"
cat <<'EOF'

上传到 MCSManager 后，实例里这样填：

  实例目录（工作目录/cwd）：  解压出来的服务器根目录（有 server.jar 的那一层）
  启动命令（startCommand）：
      java -Xms4G -Xmx6G -jar server.jar nogui
      # 面板上 Java 不在 PATH 时用绝对路径：/usr/lib/jvm/java-25-openjdk/bin/java
  停止命令（stopCommand）：
      stop
  端口：使用包内 server.properties 的 server-port，并与面板端口映射及 Velocity 后端一致。
EOF
