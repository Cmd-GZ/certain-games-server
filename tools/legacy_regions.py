"""Shared checks for the upgraded worlds supplied to the two 1.8 importers."""
from pathlib import Path
import re
import subprocess


def slots(header: bytes) -> set[int]:
    if len(header) < 8192:
        raise ValueError("invalid region header")
    return {i for i in range(1024) if header[4*i:4*i+4] != bytes(4)}


def check_slots(original: set[int], upgraded: Path) -> None:
    if upgraded.is_symlink() or not upgraded.is_file():
        raise ValueError(f"missing upgraded region file {upgraded}")
    with upgraded.open("rb") as f:
        if not original.issubset(slots(f.read(8192))):
            raise ValueError(f"{upgraded} is missing original chunks")


def copy_regions(source: Path, destination: Path) -> None:
    """Copy MCA files and their external chunks only. Never copy world identity files."""
    for kind in ("region", "entities", "poi"):
        folder = source / kind
        if not folder.is_dir():
            continue
        files = [f for f in folder.iterdir() if f.is_file() and not f.is_symlink()
                 and re.fullmatch(r"(?:r\.-?\d+\.-?\d+\.mca|c\.-?\d+\.-?\d+\.mcc)", f.name)]
        if files:
            (destination / kind).mkdir(exist_ok=True)
            subprocess.run(["cp", "-p", "--reflink=auto", "--", *files, destination / kind], check=True)
