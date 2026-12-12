#!/usr/bin/env python3
"""Import the configured 1.8 Bridge arena into a stopped Paper 26.2 server."""
import argparse
import fcntl
import re
import shutil
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZipFile

from legacy_regions import check_slots, copy_regions, slots


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("archive", type=Path, help="upstream 1.8pvp.zip")
    parser.add_argument("server", type=Path, help="Paper 26.2 server root")
    parser.add_argument("--converted", type=Path, help="pre-upgraded template directory")
    parser.add_argument("--legacy-records", action="store_true", help="copy old stats and kit layouts if absent")
    args = parser.parse_args()
    dimensions = args.server / "world" / "dimensions" / "minecraft"
    if not dimensions.is_dir() or not (args.server / "plugins").is_dir():
        parser.error("expected a Paper 26.2 server directory")
    target = dimensions / "tmpl_warbridge"
    region_pattern = re.compile(r"战桥1v1/region/r\.-?\d+\.-?\d+\.mca")
    with (args.server / "world/session.lock").open("a+b") as lock, ZipFile(args.archive) as archive:
        try:
            fcntl.lockf(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            parser.error("stop the server before importing")
        if target.exists():
            parser.error(f"{target} already exists")
        entries = [entry for entry in archive.infolist() if region_pattern.fullmatch(entry.filename)]
        if not entries:
            parser.error("archive does not contain the configured 战桥1v1 world's regions")
        with TemporaryDirectory(prefix=".warbridge-", dir=dimensions) as tmp:
            template = Path(tmp) / "tmpl_warbridge"
            region = template / "region"
            region.mkdir(parents=True)
            if args.converted:
                converted_regions = args.converted / "region"
                for entry in entries:
                    with archive.open(entry) as source:
                        check_slots(slots(source.read(8192)), converted_regions / Path(entry.filename).name)
                copy_regions(args.converted, template)
            else:
                for entry in entries:
                    with archive.open(entry) as source, (region / Path(entry.filename).name).open("xb") as destination:
                        shutil.copyfileobj(source, destination)
            template.rename(target)
        if args.legacy_records:
            records = args.server / "plugins" / "WarBridge"
            records.mkdir(parents=True, exist_ok=True)
            for name in ("stats.yml", "kits.yml"):
                destination = records / name
                entry = f"plugins/Bridge/{name}"
                if not destination.exists() and entry in archive.namelist():
                    with archive.open(entry) as source, destination.open("xb") as out:
                        shutil.copyfileobj(source, out)
    print(f"Imported {len(entries)} region files into {target}")


if __name__ == "__main__":
    main()
