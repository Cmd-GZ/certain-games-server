#!/usr/bin/env bash
# 在全新的平坦测试世界复现天坑榜单、死亡、重生、退服和跨游戏加入。源服只提供 Paper 运行时。
# 先跑 tools/build.sh --deploy，再运行 tools/smoke-skypit.sh <含 server.jar 的目录>。
set -euo pipefail
umask 077
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SOURCE="${1:?用法：tools/smoke-skypit.sh <Paper 26.2 目录>}"
SOURCE="$(realpath -e -- "$SOURCE")"
JARS="$ROOT/.server/deploy/plugins"
if ! grep -qx 'eula=true[[:space:]]*' "$SOURCE/eula.txt" || [[ ! -f "$SOURCE/server.jar" ]]; then
    echo "请指定已接受 EULA 的 Paper 26.2 运行时目录" >&2
    exit 2
fi
export SMOKE_PORT="${SMOKE_PORT:-25681}"
if [[ ! $SMOKE_PORT =~ ^[1-9][0-9]{0,4}$ ]] || (( SMOKE_PORT > 65535 )); then
    echo "SMOKE_PORT 无效" >&2
    exit 2
fi
export SMOKE_LOG="${SMOKE_LOG:-$ROOT/.server/smoke-skypit.log}"
export SMOKE_FAKE_LOG="${SMOKE_FAKE_LOG:-${SMOKE_LOG%.log}-client.log}"
for log in "$SMOKE_LOG" "$SMOKE_FAKE_LOG"; do
    if [[ "$(realpath -m -- "$log")" == "$SOURCE"/* ]]; then
        echo "测试日志不能写入源服目录" >&2
        exit 2
    fi
done
SERVER="$(mktemp -d "$ROOT/.server/.pit.XXXXXXXX")"
trap 'rm -rf -- "$SERVER"' EXIT
for name in server.jar eula.txt cache libraries versions; do
    cp -a --reflink=auto -- "$SOURCE/$name" "$SERVER/"
done
if [[ -n "$(find "$SERVER" -type l -print -quit)" ]]; then
    echo "运行时含软链接，无法保证与源服隔离" >&2
    exit 2
fi
for plugin in MiniGameLib HubCore SkyPit CloudWalk; do
    mkdir -p "$SERVER/plugins/$plugin"
    cp -- "$JARS/$plugin.jar" "$SERVER/plugins/"
done
cat > "$SERVER/server.properties" <<EOF
server-ip=127.0.0.1
server-port=$SMOKE_PORT
online-mode=false
enforce-secure-profile=false
spawn-protection=0
level-type=minecraft:flat
generator-settings={"layers":[{"height":121,"block":"minecraft:stone"}],"biome":"minecraft:plains"}
generate-structures=false
allow-flight=true
view-distance=5
simulation-distance=4
EOF
echo 'templates: {}' > "$SERVER/plugins/MiniGameLib/templates.yml"
echo 'maps: {}' > "$SERVER/plugins/MiniGameLib/maps.yml"
cat > "$SERVER/plugins/HubCore/config.yml" <<'EOF'
lobby: {world: world, x: 0.5, y: 57, z: 0.5}
lock-inventory: false
EOF
echo 'games: {cloudwalk: {requires-plugin: CloudWalk, menu-command: cloudwalk}}' > "$SERVER/plugins/HubCore/games.yml"
cat > "$SERVER/plugins/CloudWalk/config.yml" <<'EOF'
region: {world: world, x1: -48, y1: 83, z1: -21, x2: -13, y2: 87, z2: 14}
start: {world: world, x: -31, y: 83, z: -3}
EOF
cat > "$SERVER/plugins/SkyPit/config.yml" <<'EOF'
region: {world: world, x1: 3, y1: 56, z1: -4, x2: 10, y2: 60, z2: 4}
entry: {world: world, x: -2.5, y: 57, z: 0.5}
leaderboards:
  - {world: world, x: 2048.5, y: 58, z: 0.5}
kit:
  slots:
    '0': {==: org.bukkit.inventory.ItemStack, DataVersion: 4903, id: minecraft:stone_sword, count: 1, schema_version: 1}
EOF

# 两人从同一侧入场。A 在死亡界面点击重生，之后完全不移动，不能靠越界事件归还装备。
# B 继续战斗，随后退出。A 跨游戏进出后再次阵亡，未点击重生就断线。
declare -a commands=(
    [0]='gamerule minecraft:immediate_respawn false'
    [1]='item replace entity PitAlpha hotbar.7 with minecraft:emerald 7'
    [2]='item replace entity PitAlpha weapon.offhand with minecraft:torch'
    [3]='item replace entity PitAlpha armor.head with minecraft:iron_helmet'
    [4]='data get entity PitAlpha Inventory'
    [5]='minecraft:experience set PitAlpha 9 levels'
    [9]='execute if items entity PitAlpha hotbar.0 minecraft:stone_sword if items entity PitBeta hotbar.0 minecraft:stone_sword run say PIT_EQUIPPED'
    [10]='hub doctor'
    [11]='minecraft:kill PitAlpha'
    [13]='data get entity PitAlpha Health'
    [17]='execute positioned 3.5 57 0.5 if entity @a[name=PitAlpha,level=9] unless entity @e[type=minecraft:experience_orb,distance=..5] unless entity @e[type=minecraft:item,distance=..5] run say PIT_NO_DROPS'
    [18]='execute positioned -2.5 57 0.5 if entity @a[name=PitAlpha,distance=..0.1] if items entity PitBeta hotbar.0 minecraft:stone_sword if items entity PitAlpha armor.head minecraft:iron_helmet if items entity PitAlpha weapon.offhand minecraft:torch unless items entity PitAlpha hotbar.0 minecraft:stone_sword run say PIT_AT_ENTRY'
    [19]='data get entity PitAlpha Inventory'
    [20]='hub doctor'
    # 榜单远离出生区、天坑和跑道。B 退场后走访，不能靠坑内事件或手动刷新生成。
    [21]='execute unless loaded 2048 58 0 run say PIT_BOARD_COLD'
    [22]='minecraft:scoreboard objectives add pit_board dummy'
    [23]='minecraft:tp PitBeta 2048.5 57 2.5'
    [24]='hub doctor'
    [28]='hub doctor'
    [29]='execute positioned 2048.5 58 0.5 if entity @e[type=minecraft:text_display,distance=..0.1] run say PIT_BOARD_VISIBLE'
    # 同时检查删除和恢复的数量，避免未真正删除或重复生成时误报通过。
    [30]='execute positioned 2048.5 58 0.5 store result score removed pit_board run minecraft:kill @e[type=minecraft:text_display,distance=..0.1]'
    [32]='hub doctor'
    [34]='execute positioned 2048.5 58 0.5 store result score restored pit_board if entity @e[type=minecraft:text_display,distance=..0.1]'
    [35]='execute if score removed pit_board matches 1 if score restored pit_board matches 1 run say PIT_BOARD_RESTORED'
    [37]='execute if items entity PitAlpha hotbar.0 minecraft:stone_sword run say PIT_REJOINED'
    [38]='minecraft:kill PitAlpha'
    [39]='data get entity PitAlpha Health'
    [48]='execute positioned 0.5 57 0.5 as @a[name=PitAlpha,distance=..0.1] if items entity @s hotbar.4 minecraft:compass unless items entity @s hotbar.0 minecraft:stone_sword run say PIT_BACK_IN_LOBBY'
    [49]='skypit info'
    [50]='hub doctor'
)
for ((i=0; i<=50; i++)); do echo "${commands[i]:-list}"; done > "$SERVER/commands.txt"
alpha='1:@loaded;1:@combat;4:@move=2.5,57,0.5;1:@move=3.5,57,0.5;8:@respawn;1:@loaded;10:cloudwalk join easy;4:cloudwalk leave;4:@move=2.5,57,0.5;1:@move=3.5,57,0.5;6:@reconnect;2:@loaded'
beta='1:@loaded;5:@move=2.5,57,1.5;1:@move=4.5,57,1.5;15:skypit leave'
rc=0
bash "$ROOT/tools/smoke.sh" --server "$SERVER" --commands "$SERVER/commands.txt" \
    --fake-player PitAlpha,PitBeta --fake-delay 0 --fake-stay 40 --fake-commands "$alpha;;$beta" \
    --expect PIT_EQUIPPED --expect PIT_NO_DROPS --expect PIT_AT_ENTRY --expect PIT_REJOINED --expect PIT_BACK_IN_LOBBY \
    --expect PIT_BOARD_COLD --expect PIT_BOARD_VISIBLE --expect PIT_BOARD_RESTORED \
    --expect 'cloudwalk/跑道-1 \[RUNNING\] 1 人' || rc=$?

# 即使外部查询失败也给出单独的玩法断言，保留通用冒烟的失败状态。
python3 - "$SMOKE_LOG" "$SMOKE_FAKE_LOG" <<'PY'
import re
import sys
from pathlib import Path

log, client = [Path(p).read_text() for p in sys.argv[1:]]
# Paper 控制台可能逐字段着色，包括物品数量、生命值和 /skypit info 的数字。
log = re.sub(r"\x1b\[[0-9;]*m", "", log)
if not re.search(r"场内战斗人数：0\b", log):
    sys.exit("离开后天坑仍有人或未收到场内人数")
inv = re.findall(r"PitAlpha has the following entity data: (\[\{.*)", log)
if len(inv) != 2 or inv[0] != inv[1] or not all(s in inv[0] for s in ("emerald", "count: 7", "compass")):
    sys.exit("重生背包不匹配")
if log.count("PitAlpha has the following entity data: 0.0f") != 2 or "重连后进入游戏阶段" not in client:
    sys.exit("未完整执行死亡重生及断线重连")
chain = re.findall(r"\[归属\] (\d+) 人有归属", log)
if chain != ["2", "1", "0", "1", "0", "0"]:
    sys.exit(f"天坑和云中漫步的归属人数异常 {chain}")
print("天坑重生背包、断线及归属人数检查通过")
PY
exit "$rc"
