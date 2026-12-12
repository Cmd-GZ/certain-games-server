#!/usr/bin/env bash
# 在交付包的隔离副本上验证两款街机游戏。无需测试插件，不更改随机池。
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SERVER="${1:?用法：tools/smoke-knockback.sh 隔离服目录}"
PROPS="$SERVER/server.properties"
if ! grep -qx 'server-ip=127.0.0.1' "$PROPS" || ! grep -qx 'online-mode=false' "$PROPS"; then
    echo "需要只在本机回环地址监听的离线测试副本" >&2
    exit 2
fi
export SMOKE_PORT="$(sed -n 's/^server-port=//p' "$PROPS")"
export SMOKE_LOG="${SMOKE_LOG:-$ROOT/.server/smoke-knockback.log}"
export SMOKE_FAKE_LOG="${SMOKE_FAKE_LOG:-${SMOKE_LOG%.log}-client.log}"
CMDS="$(mktemp)"
trap 'rm -f -- "$CMDS"' EXIT

# smoke.sh 从四个玩家就绪起每秒发一条命令。用整数秒标明操作时间，
# 对齐假玩家脚本，在同一房内用相隔一格的站位比较两种道具。
declare -a commands=(
    [0]='hub create knockback knockback_mini_game room_pick'
    [1]='hub create hillking hillking_mini_game room_cod'
    [7]='hub start room_pick'
    [13]='hub doctor'
    [14]='execute as PickA at @s run tp @s 290 28 -185 -90 0'
    [15]='execute as PickB at @s run tp @s 291 28 -185 90 0'
    [19]='data get entity PickB Health'
    [20]='execute as PickA at @s run tp @s 280 45 -226 0 -90'
    [21]='execute as PickB at @s run tp @s 280 135 -226 0 90'
    [29]='data get entity PickB Health'
    [30]='execute as PickB at @s run tp @s 280 -63 -226'
    [34]='hub start room_cod'
    [40]='hub doctor'
    [42]='execute as PickA at @s run tp @s 624 53 303 -90 0'
    [43]='execute as FishD at @s run tp @s 625 53 303 90 0'
    [47]='data get entity FishD Health'
    [49]='hub room delete room_cod'
    [51]='hub doctor'
)
for ((i=0; i<=51; i++)); do echo "${commands[i]:-list}"; done > "$CMDS"

# t=18 铁镐。t=24 垂直发射，连点两次，随后投掷者在风弹命中前转到高台之王。
# t=32 第二名玩家落入虚空，第三名玩家胜出。t=46 在另一间用咸鱼命中第四名玩家。
first='0:@combat;5:hub join room_pick;8:@loaded;4:@slot=1;1:@hit=PickB;5:@slot=2;1:@use;0:@use;1:hub;1:hub join room_cod;14:@loaded;5:@slot=1;1:@hit=FishD'
target='0:@combat;5:hub join room_pick;8:@loaded;19:@move=280,-65,-226'
other='5:hub join room_pick;8:@loaded'
fish='0:@combat;5:hub join room_cod;35:@loaded'
"$ROOT/tools/smoke.sh" --server "$SERVER" --commands "$CMDS" \
    --fake-player PickA,PickB,PickC,FishD --fake-delay 0 --fake-stay 55 \
    --fake-commands "$first;;$target;;$other;;$fish" \
    --expect 'knockback/room_pick \[RUNNING\] 3 人' \
    --expect 'hillking/room_cod \[RUNNING\] 2 人' \
    --expect '击退大战（第一/二/三名 1/1/0 人）' \
    --expect '已删除房间 room_pick' --expect '已删除房间 room_cod' \
    --expect '归属链自检通过' --expect 'JAVA_EXIT=0' \
    --reject '没有会话|归属链自检失败|会串台|\[/hub join\] 失败|generated an exception'

# 检查客户端实际收到的冷却和速度。服务端即使吞掉全部命中，对局仍能正常创建和收场。
python3 - "$SMOKE_FAKE_LOG" "$SMOKE_LOG" <<'PY'
from pathlib import Path
import re, sys

client, server = (Path(p).read_text() for p in sys.argv[1:])
server = re.sub(r'\x1b\[[\d;]*m', '', server)


def require(ok, description):
    if not ok:
        sys.exit("未通过 " + description)
    print("通过 " + description)


for item, ticks in [('iron_pickaxe', 8), ('wind_charge', 10), ('cod', 6)]:
    require(client.count(f"[PickA] cooldown minecraft:{item} {ticks}\n") == 1, item + " 冷却")
for name, vertical in [('PickB', '0.450'), ('FishD', '0.500')]:
    require(f"[{name}] motion 1.200 {vertical} 0.000" in client, name + " 近战击退")
    health = re.findall(name + r' has the following entity data: ([0-9.]+)', server)
    require(len(health) == (2 if name == 'PickB' else 1) and all(float(h) == 20 for h in health), name + " 免伤")
    received = re.findall(r'\[' + name + r'\] health ([0-9.]+)', client)
    require(received and all(float(h) == 20 for h in received), name + " 客户端全程满血")
after = client.partition('[PickA] 发送命令：/hub join room_cod')[2]
require(after, '投掷者已换房')
require(any(float(y) > .1 for y in re.findall(r'\[PickB\] motion \S+ (\S+)', after)), '换房后风弹命中原局')
PY
