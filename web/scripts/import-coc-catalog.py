"""Build the offline village catalog and its thumbnail sheets from pinned public sources."""
import argparse
import hashlib
import io
import json
import re
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from urllib.parse import quote
from urllib.request import urlopen

from PIL import Image

KING = ('ClashKingInc/ClashKingAssets', '9446c022333c591c4cab4422d745f4e90b1d3b00')
TRACKER = ('MasteR-NY/CoC-Base-Tracker', '95b96db4a34120ee99d1c815309cbf68aaf62ed4')
KINDS = ('buildings', 'traps', 'troops', 'spells', 'heroes', 'pets', 'equipment',
         'helpers', 'guardians')
SUPPLEMENTAL_KINDS = {'crafted-defense', 'crafting-module', 'equipment', 'helpers'}
WEB = Path(__file__).resolve().parents[1]
CELL, GRID = 96, 8


def load(url, cache):
    cached = cache / hashlib.sha256(url.encode()).hexdigest()
    if not cached.exists():
        failure = None
        for _ in range(3):
            try:
                with urlopen(url, timeout=30) as response:
                    cached.write_bytes(response.read())
                break
            except OSError as error:
                failure = error
        else:
            raise failure
    return cached.read_bytes()


def raw(source, path, cache):
    repo, revision = source
    return load(f'https://raw.githubusercontent.com/{repo}/{revision}/{quote(path)}', cache)


def tree(source, cache):
    repo, revision = source
    result = json.loads(load(f'https://api.github.com/repos/{repo}/git/trees/{revision}?recursive=1', cache))
    if result.get('truncated'):
        raise ValueError(f'Incomplete Git tree for {repo}')
    return {entry['path']: entry['sha'] for entry in result['tree'] if entry['type'] == 'blob'}


def name_path(name):
    return name.lower().replace(' ', '_').replace('.', '').replace('?', '').replace('’', '').replace('\\q', '')


def king_art(kind, item, assets):
    slug = name_path(item['name'])
    folder = 'builder-base' if item.get('village') == 'builderBase' else 'home-village'
    if kind in ('buildings', 'traps'):
        pattern = re.compile(fr'assets/{kind}/{folder}/{re.escape(slug)}/level_(\d+)\.webp')
        levels = {int(match[1]): path for path in assets if (match := pattern.fullmatch(path))}
        return None, levels
    paths = {
        'helpers': [f'{kind}/{slug}.webp', f'{kind}/{slug}/icon.webp'],
    }.get(kind, [f'{kind}/{slug}/icon.webp', f'{kind}/{slug}.webp'])
    return next((f'assets/{path}' for path in paths if f'assets/{path}' in assets), None), {}


def thumbnail(source_path, cache):
    source, path = source_path
    with Image.open(io.BytesIO(raw(source, path, cache))) as original:
        art = original.convert('RGBA')
    art.thumbnail((CELL - 8, CELL - 8), Image.Resampling.LANCZOS)
    return art


def write_boost_icons(cache):
    sources = {
        'builder_boost': 'magic_items/builder_potion.webp',
        'lab_boost': 'magic_items/research_potion.webp',
        'pet_boost': 'magic_items/pet_potion.webp',
        'builder_consumable': 'magic_snacks/builder_bite.webp',
        'lab_consumable': 'magic_snacks/study_soup.webp',
        'clocktower_boost': 'buildings/builder-base/clock_tower/level_10.webp',
    }
    directory = WEB / 'public/coc-village/boosts'
    directory.mkdir(parents=True, exist_ok=True)
    for key, path in sources.items():
        with Image.open(io.BytesIO(raw(KING, f'assets/{path}', cache))) as original:
            art = original.convert('RGBA')
        # Remove transparent padding so the item remains recognizable at badge size.
        art = art.crop(art.getchannel('A').getbbox())
        art.thumbnail((96, 96), Image.Resampling.LANCZOS)
        art.save(directory / f'{key}.webp', 'WEBP', quality=87)


def write_upgrades(records):
    entries = {}
    for kind, items in records.items():
        for item in items:
            levels = {}
            for level in item.get('levels', []):
                seconds = level.get('upgrade_time', level.get('build_time'))
                cost = level.get('upgrade_cost', level.get('build_cost'))
                if not isinstance(level.get('level'), int) or not isinstance(seconds, (int, float, type(None))):
                    continue
                if not isinstance(cost, (dict, int, float)):
                    continue
                hall = level.get('required_townhall')
                if not isinstance(hall, int) or hall < 1:
                    continue
                levels[str(level['level'])] = [hall, seconds, cost]
            if levels:
                entries[str(item['_id'])] = {
                    'levels': levels, 'resource': item.get('upgrade_resource'),
                    'hero': item.get('hero'), 'kind': kind,
                }
    output = json.dumps(entries, ensure_ascii=False, separators=(',', ':'), sort_keys=True)
    (WEB / 'src/coc-upgrades.json').write_text(output + '\n', encoding='utf-8')


def build(cache):
    write_boost_icons(cache)
    with ThreadPoolExecutor(max_workers=20) as workers:
        king_tree = workers.submit(tree, KING, cache)
        tracker_tree = workers.submit(tree, TRACKER, cache)
        records = {kind: workers.submit(raw, KING, f'assets/static_data/{kind}.json', cache) for kind in KINDS}
        localized = workers.submit(raw, KING, 'assets/translations/CN.json', cache)
        tracker_files = {name: workers.submit(raw, TRACKER, f'app/src/main/assets/{name}.json', cache)
                         for name in ('item-identities', 'level-art')}
        king, tracker = king_tree.result(), tracker_tree.result()
        chinese = json.loads(localized.result())
        identities = json.loads(tracker_files['item-identities'].result())['items']
        tracker_levels = json.loads(tracker_files['level-art'].result())['items']
        sprites, by_blob, items = [], {}, {}

        def sprite(source, path):
            assets = king if source == KING else tracker
            if not path or path not in assets:
                return None
            blob = assets[path]
            if blob not in by_blob:
                by_blob[blob] = len(sprites)
                sprites.append((source, path))
            return by_blob[blob]

        def tracker_sprite(stem):
            if stem:
                return sprite(TRACKER, f'app/src/main/res/drawable-nodpi/{stem}.webp')
            return None

        game_data = {kind: json.loads(fetch.result())['items'] for kind, fetch in records.items()}
        write_upgrades(game_data)
        for kind, entries in game_data.items():
            for item in entries:
                item_id = str(item['_id'])
                entry = {'name': item['name']}
                translated = chinese.get(item.get('TID', {}).get('name'))
                if translated and not translated.startswith('TID_'):
                    entry['zh'] = translated
                icon, levels = king_art(kind, item, king)
                tiles = {str(level): sprite(KING, path) for level, path in sorted(levels.items())}
                for level, stem in tracker_levels.get(item_id, {}).items():
                    if level.isdigit() and level not in tiles and (tile := tracker_sprite(stem)) is not None:
                        tiles[level] = tile
                icon_tile = sprite(KING, icon)
                if icon_tile is None:
                    icon_tile = tracker_sprite(identities.get(item_id, {}).get('icon'))
                if icon_tile is not None:
                    entry['icon'] = icon_tile
                if tiles:
                    entry['levels'] = tiles
                items[item_id] = entry

        for item_id, item in identities.items():
            if item_id in items or item['kind'] not in SUPPLEMENTAL_KINDS:
                continue
            tile = tracker_sprite(item.get('icon'))
            items[item_id] = {'name': item['name']}
            if tile is not None:
                items[item_id]['icon'] = tile

        # Changes to the atlas order require an updated URL for cached web clients.
        edition = KING[1][:8] + '-upgrades'
        directory = WEB / 'public/coc-village' / edition
        directory.mkdir(parents=True, exist_ok=True)
        for start in range(0, len(sprites), GRID * GRID):
            sheet = Image.new('RGBA', (CELL * GRID, CELL * GRID))
            for cell, art in enumerate(workers.map(lambda source: thumbnail(source, cache),
                                                    sprites[start:start + GRID * GRID])):
                x = (cell % GRID) * CELL + (CELL - art.width) // 2
                y = (cell // GRID) * CELL + (CELL - art.height) // 2
                sheet.paste(art, (x, y))
            sheet.save(directory / f'{start // (GRID * GRID)}.webp', 'WEBP', quality=82, method=6)
        entries = ',\n'.join(
            f'    "{item_id}": {json.dumps(item, ensure_ascii=False, separators=(",", ":"))}'
            for item_id, item in sorted(items.items(), key=lambda entry: int(entry[0]))
        )
        (WEB / 'src/coc-catalog.json').write_text(
            f'{{\n  "edition": "{edition}",\n  "grid": {GRID},\n  "items": {{\n{entries}\n  }}\n}}\n',
            encoding='utf-8')
        print(f'{len(items)} IDs, {len(sprites)} unique thumbnails')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--cache', type=Path, required=True)
    parser.add_argument('--upgrades-only', action='store_true')
    args = parser.parse_args()
    args.cache.mkdir(parents=True, exist_ok=True)
    if args.upgrades_only:
        write_upgrades({kind: json.loads(raw(KING, f'assets/static_data/{kind}.json', args.cache))['items']
                        for kind in KINDS})
    else:
        build(args.cache)
