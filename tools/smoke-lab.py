#!/usr/bin/env python3
"""从停服的本机试玩目录复制一份临时服，验证末日降临和惊天矿工团。"""
import argparse
import os
from pathlib import Path
import re
import runpy
import subprocess
import tempfile


ROOT = Path(__file__).resolve().parents[1]
STOPPED = runpy.run_path(str(ROOT / "tools/server-guard.py"))["stopped"]


def map_key(text):
    if not re.fullmatch(r"[\w.-]+", text):
        raise argparse.ArgumentTypeError("请使用地图键，不能含空格或命令分隔符")
    return text


def verify(log, disaster, solo, team):
    clean = re.sub(r"\x1b\[[\d;]*m", "", log)
    rest = clean
    paired_arenas = []
    for room, game, key, count in (
        ("room_lab_a", "disaster", disaster, 2),
        ("room_lab_b", "disaster", disaster, 1),
        ("room_mine_solo", "blockedcombat", solo, 2),
        ("room_mine_team", "blockedcombat", team, 1),
    ):
        before, marker, rest = rest.partition("已删除房间 " + room)
        if f"ok=true game={game} map={key} room={room} " not in clean:
            raise SystemExit(f"未按指定地图创建 {room}")
        # 地图键和比赛区名称可以不同。doctor 最多列出八块区域，完整会话清单不截断。
        active = re.findall(rf"- {game}/(.+?) \[RUNNING\] 2 人", before)
        if not marker or len(active) != count:
            raise SystemExit(f"{room} 收场前应有 {count} 间两人对局，实际为 {active}")
        if count == 2:
            paired_arenas = active
        elif active[0] not in paired_arenas:
            raise SystemExit(f"{room} 剩余场地与原来的两房不符")
    if "归属链自检通过" not in rest or "未发现重叠" not in rest:
        raise SystemExit("四间房收场后缺少归属链或区域检查结果")
    if re.search(r"(disaster|blockedcombat)/.+? \[(WAITING|RUNNING|ENDING)\]", rest):
        raise SystemExit("收场后仍有测试对局")


def run(args, temp):
    server = temp / "server"
    source = args.server.resolve()
    with STOPPED(source):
        props = dict(line.split("=", 1) for line in (source / "server.properties").read_text().splitlines()
                     if "=" in line and not line.startswith("#"))
        if props.get("server-ip") != "127.0.0.1" or props.get("online-mode") != "false":
            raise SystemExit("只接受监听本机回环地址的离线试玩服")
        for jar in ("BlockedCombat.jar", "Disaster.jar"):
            if not (source / "plugins" / jar).is_file():
                raise SystemExit(f"试玩服缺少 {jar}")
        if any(p.is_symlink() for p in source.rglob("*")):
            raise SystemExit("试玩服含符号链接，无法保证临时副本独立")
        subprocess.run(["cp", "-a", "--reflink=auto", source, server], check=True)
    for folder in (server / "world", *(server / "world/dimensions").glob("*/*")):
        for name in ("session.lock", "level.dat_old", "data/paper/metadata.dat"):
            (folder / name).unlink(missing_ok=True)
    port = props["server-port"]
    # smoke.sh 等全部玩家就绪后，每秒发送一条控制台命令。
    steps = {
        0: f"hub create disaster {args.disaster} room_lab_a",
        1: f"hub create disaster {args.disaster} room_lab_b",
        8: "hub start room_lab_a", 9: "hub start room_lab_b",
        15: "hub doctor", 16: "hub room delete room_lab_a",
        17: "hub doctor", 18: "hub room delete room_lab_b",
        20: f"hub create blockedcombat {args.solo} room_mine_solo",
        21: f"hub create blockedcombat {args.team} room_mine_team",
        28: "hub start room_mine_solo", 29: "hub start room_mine_team",
        39: "hub doctor", 40: "hub room delete room_mine_solo",
        41: "hub doctor", 42: "hub room delete room_mine_team",
        44: "hub doctor",
    }
    commands = temp / "commands"
    commands.write_text("".join(steps.get(i, "list") + "\n" for i in range(max(steps) + 1)))
    first = "5:hub join room_lab_a;6:@loaded;14:hub join room_mine_solo;7:@loaded"
    second = first.replace("lab_a", "lab_b").replace("mine_solo", "mine_team")
    log = ROOT / ".server/smoke-lab.log"
    subprocess.run([
        ROOT / "tools/smoke.sh", "--server", server, "--commands", commands, "--timeout", "120",
        "--fake-player", "LabOne,LabTwo,LabThree,LabFour", "--fake-delay", "0", "--fake-stay", "50",
        "--fake-commands", ";;".join((first, first, second, second)),
        "--reject", "归属链自检失败|没有会话|会串台|generated an exception|加入房间失败",
    ], env=dict(os.environ, SMOKE_LOG=str(log), SMOKE_PORT=port,
                SMOKE_FAKE_LOG=str(log.with_name("smoke-lab-client.log"))), check=True)
    verify(log.read_text(), args.disaster, args.solo, args.team)
    if any((server / "world/dimensions/minecraft").glob("room_*")):
        raise SystemExit("关服后临时副本还有房间世界")
    print("通过末日降临同图双房、四人跨游戏、矿工团个人和组队并发与先后收场检查")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("server", type=Path, help="停服的离线试玩服目录")
    parser.add_argument("--disaster", type=map_key, default="area_52")
    parser.add_argument("--solo", type=map_key, default="smoke")
    parser.add_argument("--team", type=map_key, default="team")
    with tempfile.TemporaryDirectory(dir=ROOT / ".server", prefix=".lab-smoke-") as path:
        run(parser.parse_args(), Path(path))
