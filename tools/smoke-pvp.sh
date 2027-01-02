#!/usr/bin/env bash
# 在已准备好的隔离服比较同图两种战斗规则，再让同一批玩家进战桥。
# 只绑定 127.0.0.1、允许离线直连。不要把运行服或交付原件用作测试目录。
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SERVER="${1:?用法：tools/smoke-pvp.sh 隔离服目录}"
PROPS="$SERVER/server.properties"
if ! grep -qx 'server-ip=127.0.0.1' "$PROPS" || ! grep -qx 'online-mode=false' "$PROPS"; then
    echo "需要只在本机回环地址监听的离线测试副本" >&2
    exit 2
fi
export SMOKE_PORT="$(sed -n 's/^server-port=//p' "$PROPS")"
export SMOKE_LOG="${SMOKE_LOG:-$ROOT/.server/smoke-pvp.log}"
export SMOKE_FAKE_LOG="${SMOKE_FAKE_LOG:-${SMOKE_LOG%.log}-client.log}"
CMDS="$(mktemp)"
trap 'rm -f -- "$CMDS"' EXIT

# smoke.sh 在所有人登录后每秒发一条控制台命令。第 5 秒进入两个起床房间，
# t=19 旧版木剑对皮甲和抗性 I 应剩 17.12 血，同 tick 第二次攻击不能重复扣血。
# t=25 另一人持剑格挡，t=27 用木剑反向攻击，格挡方应剩 17.84 血。
# t=37 第一组转战桥，t=54 复用旧房名开单挑并对调规则。NBT 输出可能带 ANSI 颜色。
# 删除一间后检查另一间仍在运行，最后确认两边的属性都已还原。
# 诊断仅跟随同一局的两名玩家。跨房请求不得打断它，退场后应自动关闭。
cat > "$CMDS" <<'END'
hub create classicbedwars 双人莲花 room_old
hub create classicbedwars 双人莲花 room_new --combat default
hub create warbridge 1v1 room_bridge
hub create warbridge 1v1 --combat invalid
list
list
list
hub doctor
hub start room_old
hub start room_new
combatdebug LegacyA LegacyB 45
attribute LegacyA minecraft:attack_speed get
attribute NativeA minecraft:attack_speed get
execute if items entity LegacyA weapon.mainhand *[minecraft:blocks_attacks] run say LegacyBlocking
execute if items entity NativeA weapon.mainhand *[minecraft:blocks_attacks] run say NativeBlocking
effect give LegacyA minecraft:resistance 15 0 true
execute as LegacyA at @s run tp @s -33.5 65 -84 0 0
execute as LegacyB at @s run tp @s -33.5 65 -82 180 0
execute as NativeA at @s run tp @s -33.5 65 -84 0 0
execute as NativeB at @s run tp @s -33.5 65 -82 180 0
data get entity LegacyA Health
effect clear LegacyA minecraft:resistance
execute as LegacyA at @s run tp @s -33.5 65 -84 0 0
execute as LegacyB at @s run tp @s -33.5 65 -82 180 0
data get entity NativeA Health
hub doctor
combatdebug LegacyA NativeA
list
data get entity LegacyB Health
hub stop room_old
hub stop room_new
hub doctor
attribute LegacyA minecraft:attack_speed get
list
list
list
list
list
hub start room_bridge
list
list
list
hub doctor
combatdebug LegacyA LegacyB
attribute LegacyB minecraft:attack_speed get
hub stop room_bridge
hub doctor
attribute LegacyB minecraft:attack_speed get
hub create duel PotPVP room_old
hub create duel PotPVP room_new --combat legacy-1.8
list
list
list
list
list
hub start room_old
hub start room_new
hub doctor
attribute NativeA minecraft:attack_speed get
execute if items entity NativeA weapon.mainhand *[minecraft:blocks_attacks] run say DuelLegacyBlocking
execute if items entity LegacyA weapon.mainhand *[minecraft:blocks_attacks] run say DuelNativeLeak
hub room delete room_old
attribute NativeB minecraft:attack_speed get
hub room delete room_new
hub doctor
attribute NativeB minecraft:attack_speed get
END
old='0:@combat;5:hub join room_old;8:@loaded'
old_a="$old;14:@hit=LegacyB;10:hub join room_bridge;17:hub join room_old"
old_b="$old;6:@hit=LegacyA;0:@hit=LegacyA;6:@use;12:hub join room_bridge;17:hub join room_old"
new='0:@combat;5:hub join room_new;8:@loaded'
new_a="$new;41:hub join room_new"
new_b="$new;9:@hit=NativeA;32:hub join room_new"
"$ROOT/tools/smoke.sh" --server "$SERVER" --commands "$CMDS" \
    --fake-player LegacyA,LegacyB,NativeA,NativeB --fake-delay 0 --fake-stay 40 \
    --fake-commands "$old_a;;$old_b;;$new_a;;$new_b" \
    --expect '未知战斗规则' \
    --expect 'classicbedwars/room_old \[RUNNING\] 2 人' \
    --expect 'classicbedwars/room_new \[RUNNING\] 2 人' \
    --expect 'warbridge/room_bridge \[RUNNING\] 2 人' \
    --expect '战斗诊断.*开始 classicbedwars/room_old' \
    --expect '两人需要在同一个已开局的 legacy-1.8 对局中' \
    --expect '战斗诊断.*LegacyB→LegacyA .*事件伤害=2\.88' \
    --expect '战斗诊断.*LegacyB→LegacyA .*无敌帧窗口' \
    --expect '战斗诊断.*LegacyA→LegacyB .*事件伤害=2\.16' \
    --expect '战斗诊断.*离场或结束.*LegacyA→LegacyB' \
    --expect '战斗诊断.*开始 warbridge/room_bridge' \
    --expect 'Attack Speed for entity LegacyA is 1024\.0' \
    --expect 'LegacyA has the following entity data: [^ ]*17\.1(1999[0-9]*|20*)([^0-9]|$)' \
    --expect 'LegacyB has the following entity data: [^ ]*17\.8(3999[0-9]*|40*)([^0-9]|$)' \
    --expect 'Attack Speed for entity LegacyB is 1024\.0' \
    --expect 'Attack Speed for entity NativeA is 1\.(59999[0-9]*|60*)([^0-9]|$)' \
    --expect 'Attack Speed for entity LegacyA is 4\.0' \
    --expect 'Attack Speed for entity LegacyB is 4\.0' \
    --expect 'duel/room_old \[RUNNING\] 2 人' --expect 'duel/room_new \[RUNNING\] 2 人' \
    --expect 'Attack Speed for entity NativeA is 1024\.0' \
    --expect 'Attack Speed for entity NativeB is 1024\.0' \
    --expect 'Attack Speed for entity NativeB is 4\.0' \
    --expect '(^| )LegacyBlocking' --expect 'DuelLegacyBlocking' \
    --reject 'NativeBlocking|DuelNativeLeak|没有会话|归属链自检失败|冲突 [1-9]|会串台|多房间会话是 D22 后半|generated an exception' \
    --expect '已删除房间 room_old' --expect '已删除房间 room_new' \
    --expect '已删除房间 room_bridge' --expect '归属链自检通过' --expect 'JAVA_EXIT=0'

# 原生饱和回血很快，隔几秒再读实体的 Health 时可能已经回满。直接核对受击瞬间的客户端值。
for sample in '[NativeA] health 16.800' '[LegacyA] health 17.120' '[LegacyB] health 17.840'; do
    if ! grep -Fq "$sample" "$SMOKE_FAKE_LOG"; then
        echo "未收到预期的客户端血量 $sample" >&2
        exit 1
    fi
    echo "通过 $sample"
done
