#!/usr/bin/env python3
"""Import the configured 1.8 arenas and optional player records into a stopped server.

Requires Python 3.11+ with sqlite3 and PyYAML. Only reads whitelisted cache paths.
Use --converted DIR for 26.2 regions laid out as DIR/<original map name>/region.
"""
import argparse
from contextlib import closing
import fcntl
from io import BytesIO
from pathlib import Path
import re
import sqlite3
from tempfile import TemporaryDirectory
from uuid import UUID
from zipfile import ZipFile

import yaml

from legacy_regions import check_slots, copy_regions, slots

ROOT = Path(__file__).resolve().parents[1] / '服务器小游戏插件'
CACHE = 'plugins/BedWars1058/Cache/'
REGION = re.compile(r'region/r\.-?\d+\.-?\d+\.mca')
KEY = 'classicbedwars'


def records(data):
    players = {}
    with closing(sqlite3.connect(':memory:')) as db:
        db.deserialize(data)
        db.row_factory = sqlite3.Row
        db.execute('PRAGMA trusted_schema=OFF')
        db.execute('PRAGMA query_only=ON')
        for row in db.execute('SELECT * FROM global_stats'):
            entry = players.setdefault(str(UUID(row['uuid'])), {})
            entry['name'] = row['name']
            for old in ('first_play', 'last_play', 'wins', 'looses', 'kills', 'final_kills',
                        'deaths', 'final_deaths', 'beds_destroyed', 'games_played'):
                key = old.replace('_', '-').replace('looses', 'losses')
                entry[key] = int(row[old] or 0)
        for row in db.execute('SELECT uuid, level, xp, next_cost FROM player_levels'):
            entry = players.setdefault(str(UUID(row['uuid'])), {})
            for key in ('level', 'xp', 'next_cost'):
                entry[key.replace('_', '-')] = int(row[key])
        for row in db.execute('SELECT * FROM quick_buy_2'):
            entry = players.setdefault(str(UUID(row['uuid'])), {})
            # An empty quick-buy preset is intentional and differs from a new player.
            entry['quick'] = {k[5:]: row[k].rsplit('.', 1)[-1] for k in row.keys()
                              if k.startswith('slot_') and row[k]}
    return {'players': players}


def stage_map(source, name, destination, converted):
    if not re.fullmatch(r'[\w-]+', name):
        raise ValueError(f'unsafe map name {name!r}')
    arena = yaml.safe_load(source.read(f'plugins/BedWars1058/Arenas/{name}.yml'))
    if not arena.get('Team') or not arena.get('waiting', {}).get('Loc'):
        raise ValueError(f'{name} lacks teams or waiting spawn')
    with ZipFile(BytesIO(source.read(f'{CACHE}{name}.zip'))) as cache:
        regions = [e for e in cache.infolist() if REGION.fullmatch(e.filename)]
        if not regions:
            raise ValueError(f'{name} has no regions')
        (destination / 'region').mkdir(parents=True)
        count = 0
        for entry in regions:
            raw = cache.read(entry)
            original = slots(raw)
            count += len(original)
            if converted:
                check_slots(original, converted / name / entry.filename)
            else:
                (destination / entry.filename).write_bytes(raw)
        if converted:
            copy_regions(converted / name, destination)
    return count


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('archive', type=Path)
    parser.add_argument('server', type=Path)
    parser.add_argument('--converted', type=Path)
    parser.add_argument('--legacy-records', action='store_true')
    args = parser.parse_args()
    dimensions = args.server / 'world/dimensions/minecraft'
    if not dimensions.is_dir() or not (args.server / 'plugins').is_dir():
        parser.error('expected a Paper 26.2 server directory')
    lib = ROOT / 'MiniGameLib/src/main/resources'
    maps = yaml.safe_load((lib / 'maps.yml').read_text(encoding='utf-8'))['maps'][KEY]
    templates = yaml.safe_load((lib / 'templates.yml').read_text(encoding='utf-8'))['templates']
    legacy = args.server / 'plugins/ClassicBedWars/legacy.yml'
    with (args.server / 'world/session.lock').open('a+b') as lock, ZipFile(args.archive) as archive, \
            TemporaryDirectory(prefix='.classic-', dir=dimensions) as temp:
        try:
            fcntl.lockf(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            parser.error('stop the server before importing')
        staged = []
        total = 0
        for name, plan in maps.items():
            folder = templates[plan['entry']['template']]['folder']
            if not re.fullmatch('tmpl_cbw_[a-z0-9_]+', folder):
                parser.error(f'unexpected template name {folder}')
            if (dimensions / folder).exists():
                parser.error(f'{folder} already exists, no templates overwritten')
            dest = Path(temp) / folder
            total += stage_map(archive, name, dest, args.converted)
            staged.append(dest)
        if args.legacy_records and not legacy.exists():
            stats = records(archive.read(CACHE + 'shop.db'))
            legacy.parent.mkdir(parents=True, exist_ok=True)
            with legacy.open('x', encoding='utf-8') as file:
                yaml.safe_dump(stats, file, allow_unicode=True, sort_keys=False)
            print('Imported player profiles:', len(stats['players']))
        for dest in staged:
            dest.rename(dimensions / dest.name)
        print(f'Imported {len(staged)} templates, {total} original chunks')


if __name__ == '__main__':
    main()
