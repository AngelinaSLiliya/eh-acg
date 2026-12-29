"""Build the bundled Chinese tag-name table used for search suggestions.

Source: https://github.com/EhTagTranslation/Database (CC BY-NC-SA 3.0 CN).
The pinned release asset ``db.text.json.gz`` is converted into a compact
tab-separated asset consumed by ``data/tag/TagTranslationIndex``:

    #tagdb\t1
    #source\tEhTagTranslation/Database\tv7.30812.1\tCC BY-NC-SA 3.0 CN
    #ns\tparody\t原作
    ...
    #count\t45275
    parody\tblue archive\t蔚蓝档案
    ...

Only the namespace labels, English tag names and Chinese names are kept; intro
texts, links and images are dropped. The ``rows`` (content index) and
``reclass`` (reclassification pseudo-tags) namespaces are excluded because they
are not gallery content tags. The generated asset is committed at
``app/src/main/assets/tags_zh.tsv``.

Run:
    python tools/build_tag_db.py --proxy http://127.0.0.1:7897
    python tools/build_tag_db.py --input path/to/db.text.json.gz
"""
import argparse
import gzip
import json
import re
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / 'app' / 'src' / 'main' / 'assets' / 'tags_zh.tsv'
RELEASE = 'v7.30812.1'
URL = f'https://github.com/EhTagTranslation/Database/releases/download/{RELEASE}/db.text.json.gz'
EXCLUDED_NAMESPACES = {'rows', 'reclass'}


def clean(text: str) -> str:
    return re.sub(r'\s+', ' ', text or '').strip()


def load_source(args) -> bytes:
    if args.input:
        data = Path(args.input).read_bytes()
    else:
        opener = urllib.request.build_opener()
        if args.proxy:
            opener = urllib.request.build_opener(
                urllib.request.ProxyHandler({'http': args.proxy, 'https': args.proxy})
            )
        request = urllib.request.Request(URL, headers={'User-Agent': 'eh-gallery-tagdb-builder'})
        data = opener.open(request, timeout=120).read()
    if data[:2] == b'\x1f\x8b':
        data = gzip.decompress(data)
    return data


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument('--input', help='local db.text.json.gz / db.text.json')
    parser.add_argument('--proxy', help='HTTP proxy for the download, e.g. http://127.0.0.1:7897')
    args = parser.parse_args()

    payload = json.loads(load_source(args).decode('utf-8'))
    namespaces = []
    rows = []
    for ns in payload.get('data', []):
        name = ns.get('namespace') or ''
        if not name or name in EXCLUDED_NAMESPACES:
            continue
        label = clean((ns.get('frontMatters') or {}).get('name') or '')
        namespaces.append((name, label))
        for tag, info in (ns.get('data') or {}).items():
            english = clean(tag)
            chinese = clean((info or {}).get('name') or '')
            if not english or not chinese:
                continue
            rows.append((name, english, chinese))

    rows.sort(key=lambda row: (row[0], row[1]))
    namespaces.sort(key=lambda row: row[0])

    lines = [
        '#tagdb\t1',
        f'#source\tEhTagTranslation/Database\t{RELEASE}\tCC BY-NC-SA 3.0 CN',
    ]
    lines += [f'#ns\t{name}\t{label}' for name, label in namespaces]
    lines.append(f'#count\t{len(rows)}')
    lines += [f'{name}\t{english}\t{chinese}' for name, english, chinese in rows]

    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text('\n'.join(lines) + '\n', encoding='utf-8')
    print(f'wrote {OUT.relative_to(ROOT)}: {len(rows)} tags, {OUT.stat().st_size} bytes, '
          f'{len(namespaces)} namespaces ({RELEASE})')


if __name__ == '__main__':
    main()
