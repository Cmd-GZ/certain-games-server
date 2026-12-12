#!/usr/bin/env python3
"""检查测试副本是否停服，按需部署插件。"""
import argparse
from contextlib import ExitStack, contextmanager
import fcntl
import os
from pathlib import Path
import re
import shutil
import tempfile


@contextmanager
def stopped(server, hold_fd=None, deploying=False):
    """与 Paper 的 DirectoryLock 一样锁定 session.lock，直至所有替换完成。"""
    with ExitStack() as stack:
        # 目录锁只协调本仓库的两个启动脚本。父 shell 保留同一个打开的
        # 文件描述符，这样 Python 退出后直到 JVM 停服，启动保护仍有效。
        if hold_fd is None:
            hold_fd = os.open(server, os.O_RDONLY | os.O_DIRECTORY)
            stack.callback(os.close, hold_fd)
        elif not os.path.samestat(os.fstat(hold_fd), server.stat()):
            raise SystemExit("❌ 启动脚本打开的目录与目标服务器不一致。")
        try:
            fcntl.flock(hold_fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            raise SystemExit(f"❌ {server} 有启动脚本正在运行。") from None

        # 外部面板和直接启动的 Paper 只持有世界锁。兼顾自定义主世界名。
        locks = set(server.glob("*/session.lock"))
        if deploying:
            props = server / "server.properties"
            text = props.read_text(encoding="utf-8") if props.is_file() else ""
            levels = re.findall(r"(?m)^[ \t]*level-name[ \t]*[=:][ \t]*(.+)$", text)
            level = levels[-1].strip() if levels else "world"
            primary = server / level / "session.lock"
            if primary.parent.is_dir():
                locks.add(primary)
        for path in sorted(locks):
            handle = stack.enter_context(path.open("a+b"))
            try:
                # Linux 的 flock 与 Java FileChannel.tryLock() 互不排斥。
                fcntl.lockf(handle, fcntl.LOCK_EX | fcntl.LOCK_NB)
            except BlockingIOError:
                raise SystemExit(f"❌ {path} 被占用，请先停服。") from None
        # JVM 启动早期、退出末期可能还没有锁。只检查当前副本。
        for proc in Path("/proc").glob("[0-9]*"):
            try:
                if (proc / "cwd").samefile(server) and (proc / "comm").read_text().strip() == "java":
                    raise SystemExit(f"❌ {server} 仍有 Java 进程 {proc.name}，请先停服。")
            except (FileNotFoundError, PermissionError, ProcessLookupError):
                continue  # 进程已退出或属于别的用户
        yield


def deploy(server, source):
    jars = sorted(source.glob("*.jar"))
    if not jars:
        raise SystemExit(f"❌ {source} 下没有插件，请先运行 tools/build.sh --deploy。")
    target = server / "plugins"
    target.mkdir(exist_ok=True)
    # 先全部写入临时目录。复制失败时保留原 jar，也避免截断硬链接的其他副本。
    with tempfile.TemporaryDirectory(prefix=".incoming-", dir=target) as tmp:
        for jar in jars:
            shutil.copy2(jar, tmp)
        for jar in jars:
            (Path(tmp) / jar.name).replace(target / jar.name)
    print(f"== 已部署 {len(jars)} 个 jar 到 {target}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("server", type=Path)
    parser.add_argument("--deploy", action="store_true", help="检查通过后部署构建产物")
    parser.add_argument("--hold-fd", type=int, help="由启动脚本持有的服务器目录文件描述符")
    args = parser.parse_args()
    server = args.server.resolve(strict=True)
    if not (server / "server.jar").is_file():
        parser.error(f"{server} 中没有 server.jar")
    try:
        with stopped(server, args.hold_fd, args.deploy):
            if args.deploy:
                deploy(server, Path(__file__).resolve().parents[1] / ".server/deploy/plugins")
    except OSError as error:
        raise SystemExit(f"❌ 检查或部署 {server} 失败，已中止。{error}") from error
