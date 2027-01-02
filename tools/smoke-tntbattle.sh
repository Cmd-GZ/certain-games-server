#!/usr/bin/env bash
# 两个普通玩家实测准备期互殴、正式对局的普通 TNT 和近战。只用于带交付地图的离线隔离服。
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
server="${1:?用法：tools/smoke-tntbattle.sh 隔离服目录}"
props="$server/server.properties"
if ! grep -qx 'server-ip=127.0.0.1' "$props" || ! grep -qx 'online-mode=false' "$props"; then
    echo '需要只在回环地址监听的离线测试副本' >&2
    exit 2
fi
export SMOKE_PORT="$(sed -n 's/^server-port=//p' "$props")"
export SMOKE_LOG="${SMOKE_LOG:-$root/.server/smoke-tntbattle.log}"
export SMOKE_FAKE_LOG="${SMOKE_FAKE_LOG:-${SMOKE_LOG%.log}-client.log}"
commands="$(mktemp)"
trap 'rm -f -- "$commands"' EXIT

# 用玩家自己抛出的 TNT 保留插件归属。固定弹速和爆点，消除岛屿、朝向和随机分队的影响。
# 首次近战在等待室，第二次在开局倒计时，第三次在正式对局并交换攻击方。
declare -a steps=(
    [0]='hub create tntbattle 双岛 room_fuse'
    [7]='hub doctor'
    [9]='hub start room_fuse'
    [14]='hub doctor'
    [17]='execute at FuseAlpha as @e[type=minecraft:tnt,sort=nearest,distance=..160,limit=1] run data merge entity @s {Motion:[0.0d,0.0d,0.0d],NoGravity:1b,fuse:50}'
    [18]='execute at FuseBeta run tp @e[type=minecraft:tnt,sort=nearest,distance=..240,limit=1] ~ ~ ~'
    [21]='execute at FuseBeta run tp FuseAlpha ~ ~ ~'
    [24]='hub doctor'
    [25]='hub room delete room_fuse'
    [26]='hub create memoryflip 记忆翻牌 room_fuse_next'
    [32]='hub doctor'
    [33]='hub room delete room_fuse_next'
    [35]='hub doctor'
)
for ((i=0; i<=35; i++)); do echo "${steps[i]:-list}"; done > "$commands"
join='0:@combat;3:hub join room_fuse;2:@loaded'
alpha="$join;1:@hit=FuseBeta;4:@hit=FuseBeta;3:@loaded;2:@slot=1;1:@use;13:hub join room_fuse_next"
beta="$join;8:@loaded;10:@hit=FuseAlpha;7:hub join room_fuse_next"
"$root/tools/smoke.sh" --server "$server" --commands "$commands" --timeout 120 \
    --fake-player FuseAlpha,FuseBeta --fake-delay 0 --fake-stay 15 \
    --fake-commands "$alpha;;$beta" \
    --expect 'tntbattle/room_fuse \[WAITING\] 2 人' --expect 'tntbattle/room_fuse \[RUNNING\] 2 人' \
    --expect 'FuseAlpha 的会话已绑定房间 room_fuse_next（arcade）' --expect 'FuseBeta 的会话已绑定房间 room_fuse_next（arcade）' \
    --expect '归属链自检通过' --expect 'JAVA_EXIT=0' \
    --reject '没有会话|归属链自检失败|generated an exception|加入房间失败'

# 读取客户端收到的血量包，避免 1 秒一次的控制台查询漏掉伤害或恰好碰到自然回血。
python3 - "$SMOKE_FAKE_LOG" <<'PY'
from pathlib import Path
import re
import sys

log = Path(sys.argv[1]).read_text()
before, used, after = log.partition('[FuseAlpha] 右键主手物品')
if not used or before.count('[FuseAlpha] 近战命中请求 FuseBeta') != 2:
    sys.exit('未完成准备期攻击和 TNT 发射')
if any(float(v) < 20 for v in re.findall(r'\[FuseBeta\] health ([\d.]+)', before)):
    sys.exit('准备期发生了 PvP 扣血')
values = [float(v) for v in re.findall(r'\[FuseBeta\] health ([\d.]+)', after)]
if not values or abs(min(values) - 10) > 0.1:
    sys.exit(f'满血贴身受到一发普通 TNT 应剩 10 点血，实际血量序列 {values}')
if '[FuseBeta] 近战命中请求 FuseAlpha' not in after or '[FuseAlpha] health 19.000' not in after:
    sys.exit('正式对局近战未按预期生效')
print('通过准备期免伤、贴身 TNT 扣 10 血、开局近战和跨游戏验证')
PY
