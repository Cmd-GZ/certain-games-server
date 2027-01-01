#!/usr/bin/env bash
# 用交付包的离线副本验证真实街机开关、翻牌地图复用和跨房间收场。无需测试插件。
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
server="${1:?用法：tools/smoke-mainline.sh 隔离服目录}"
props="$server/server.properties"
if ! grep -qx 'server-ip=127.0.0.1' "$props" || ! grep -qx 'online-mode=false' "$props"; then
    echo '需要只在本机回环地址监听的离线测试副本' >&2
    exit 2
fi
export SMOKE_PORT="$(sed -n 's/^server-port=//p' "$props")"
export SMOKE_LOG="${SMOKE_LOG:-$root/.server/smoke-mainline.log}"
export SMOKE_FAKE_LOG="${SMOKE_FAKE_LOG:-${SMOKE_LOG%.log}-client.log}"
commands="$(mktemp)"
trap 'rm -f -- "$commands"' EXIT

# 两组玩家同时单开。关掉第一房后验证第二房仍在运行，再让四人一起进随机派对。
declare -a steps=(
    [0]='hub create memoryflip 记忆翻牌 room_cards_a'
    [1]='hub create memoryflip 记忆翻牌 room_cards_b'
    [7]='hub start room_cards_a'
    [8]='hub start room_cards_b'
    [15]='hub doctor'
    [16]='hub room delete room_cards_a'
    [18]='hub doctor'
    [19]='hub room delete room_cards_b'
    [20]='hub create arcadeparty 迷你小游戏派对 room_pool'
    [28]='hub start room_pool'
    [34]='hub doctor'
    [35]='hub room delete room_pool'
    [38]='hub doctor'
)
for ((i=0; i<=38; i++)); do echo "${steps[i]:-list}"; done > "$commands"
a='4:hub join room_cards_a;9:@loaded;12:hub join room_pool;8:@loaded'
b='4:hub join room_cards_b;9:@loaded;12:hub join room_pool;8:@loaded'
"$root/tools/smoke.sh" --server "$server" --commands "$commands" --timeout 120 \
    --fake-player CardsA,CardsB,CardsC,CardsD --fake-delay 0 --fake-stay 45 \
    --fake-commands "$a;;$a;;$b;;$b" \
    --expect 'room_cards_a 已沿用场地 记忆翻牌 的 20 面翻牌墙' \
    --expect 'room_cards_b 已沿用场地 记忆翻牌 的 20 面翻牌墙' \
    --expect 'memoryflip/room_cards_a \[RUNNING\] 2 人' \
    --expect '房间 room_pool 提供的子游戏：.*取交集后可选 17 个' \
    --expect '已删除房间 room_pool' --expect '归属链自检通过' --expect 'JAVA_EXIT=0' \
    --reject '没有会话|归属链自检失败|会串台|\[/hub join\] 失败|generated an exception|自动铺了'

python3 - "$SMOKE_LOG" <<'PY'
from pathlib import Path
import re
import sys

log = re.sub(r'\x1b\[[\d;]*m', '', Path(sys.argv[1]).read_text())
_, deleted_a, rest = log.partition("已删除房间 room_cards_a")
between, deleted_b, _ = rest.partition("已删除房间 room_cards_b")
if not (deleted_a and deleted_b and "memoryflip/room_cards_b [RUNNING] 2 人" in between):
    sys.exit("第一房销毁后，第二房未保持两人在局")
match = re.search(r'开局 flow=party，小游戏 16 个（([^）]+)），参与者 4 人', log)
if not match or len(set(match[1].split(', '))) != 16:
    sys.exit("未在四人派对抽出 16 款不同的游戏")
print("通过双房翻牌、先后收场和四人随机派对验证")
PY
