#!/usr/bin/env python
# -*- coding: utf-8 -*-
r"""
战桥 The Bridge 构建脚本：不依赖 Maven，直接用 javac + jar。

用法:
    python build.py

可用环境变量 SPIGOT_JAR 指定服务端 jar（需要包含 net.minecraft.server.v1_8_R3 与 org.bukkit）。
默认依次尝试:
    1. ..\Plugin_Bedwars\_testserver\cache\patched_1.8.8.jar
    2. ..\Plugin_Bedwars\_testserver\paper-1.8.8-445.jar
    3. ..\Plugin_Bedwars\.m2repo\...\spigot-api-1.8.8-R0.1-SNAPSHOT.jar

注意：目标字节码为 Java 8（-source 8 -target 8），因为 1.8.8 服务端通常运行在 Java 8 上。
"""
import os
import shutil
import subprocess
import sys
import zipfile

ROOT = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(ROOT, "src", "main", "java")
RES = os.path.join(ROOT, "src", "main", "resources")
BUILD = os.path.join(ROOT, "build")
CLASSES = os.path.join(BUILD, "classes")
JAR_NAME = "Bridge-1.0.0.jar"
JAR = os.path.join(BUILD, JAR_NAME)

SIBLING = os.path.abspath(os.path.join(ROOT, "..", "Plugin_Bedwars"))
CANDIDATES = [
    os.path.join(SIBLING, "_testserver", "cache", "patched_1.8.8.jar"),
    os.path.join(SIBLING, "_testserver", "paper-1.8.8-445.jar"),
    os.path.join(SIBLING, ".m2repo", "org", "spigotmc", "spigot-api", "1.8.8-R0.1-SNAPSHOT",
                 "spigot-api-1.8.8-R0.1-SNAPSHOT.jar"),
]


def find_classpath():
    env = os.environ.get("SPIGOT_JAR")
    if env and os.path.exists(env):
        return env
    for path in CANDIDATES:
        if os.path.exists(path):
            return path
    return None


def find_tool(name):
    found = shutil.which(name)
    if found:
        return found
    java_home = os.environ.get("JAVA_HOME")
    if java_home:
        path = os.path.join(java_home, "bin", name + ".exe")
        if os.path.exists(path):
            return path
        path = os.path.join(java_home, "bin", name)
        if os.path.exists(path):
            return path
    return None


def collect_sources():
    sources = []
    for base, _, files in os.walk(SRC):
        for name in files:
            if name.endswith(".java"):
                sources.append(os.path.join(base, name))
    return sorted(sources)


def main():
    javac = find_tool("javac")
    jar = find_tool("jar")
    if not javac or not jar:
        print("[错误] 找不到 javac / jar，请安装 JDK 8+ 并把 bin 目录加入 PATH。")
        return 1

    classpath = find_classpath()
    if not classpath:
        print("[错误] 找不到 1.8.8 服务端 jar。")
        print("       可设置环境变量 SPIGOT_JAR 指向包含 net.minecraft.server.v1_8_R3 的 jar。")
        return 1

    sources = collect_sources()
    if not sources:
        print("[错误] src/main/java 下没有 Java 源码。")
        return 1

    if os.path.exists(BUILD):
        shutil.rmtree(BUILD)
    os.makedirs(CLASSES)

    print("[1/3] 编译 %d 个源文件 ..." % len(sources))
    arg_file = os.path.join(BUILD, "sources.txt")
    with open(arg_file, "w", encoding="utf-8") as handle:
        for path in sources:
            handle.write(path + "\n")

    command = [
        javac,
        "-J-Duser.language=en",
        "-J-Duser.country=US",
        "-encoding", "UTF-8",
        "-source", "8",
        "-target", "8",
        "-nowarn",
        "-cp", classpath,
        "-d", CLASSES,
        "@" + arg_file,
    ]
    result = subprocess.run(command)
    if result.returncode != 0:
        print("[错误] 编译失败。")
        return result.returncode

    print("[2/3] 复制资源文件 ...")
    for name in os.listdir(RES):
        source = os.path.join(RES, name)
        if os.path.isfile(source):
            shutil.copy2(source, os.path.join(CLASSES, name))

    print("[3/3] 打包 %s ..." % JAR_NAME)
    files = []
    for base, _, names in os.walk(CLASSES):
        for name in names:
            full = os.path.join(base, name)
            files.append((full, os.path.relpath(full, CLASSES).replace("\\", "/")))

    manifest = "Manifest-Version: 1.0\r\nCreated-By: Bridge build.py\r\n\r\n"
    with zipfile.ZipFile(JAR, "w", zipfile.ZIP_DEFLATED) as archive:
        archive.writestr("META-INF/MANIFEST.MF", manifest)
        for full, relative in files:
            archive.write(full, relative)

    size = os.path.getsize(JAR) / 1024.0
    print("")
    print("构建成功: %s (%.1f KB)" % (JAR, size))
    print("放进服务端 plugins/ 目录，重启服务器即可。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
