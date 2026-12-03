"""Assert complete specification, TGDD provenance and subtype coverage across all visible DEMO SKUs via live API."""
from pathlib import Path
import argparse, hashlib, json, urllib.request
from decimal import Decimal, InvalidOperation
from urllib.parse import urlencode

ROOT = Path(__file__).resolve().parents[1]

REQUIRED = {
    'Computer': ('CPU', 'RAM', 'STORAGE', 'DISPLAY_SIZE', 'DISPLAY_RESOLUTION', 'OS', 'WEIGHT'),
    'Smartphone': ('SOC', 'RAM', 'STORAGE', 'DISPLAY_SIZE', 'DISPLAY_RESOLUTION', 'OS', 'BATTERY', 'CAMERA_REAR', 'CAMERA_FRONT', 'WEIGHT'),
    'Peripheral': ('CONNECTOR',),
    'MobileAccessory': ('MODEL',),
}
MONITOR_REQUIRED = ('DISPLAY_SIZE', 'DISPLAY_RESOLUTION', 'REFRESH_RATE', 'PANEL_TYPE', 'PORTS', 'RESPONSE_TIME')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--settings', type=Path, default=ROOT / 'out/demo/settings.json')
    parser.add_argument('--evidence-dir', type=Path, required=True)
    parser.add_argument('--filters', action='store_true', help='Also compare hard filters, price sorts and pagination with the live catalog snapshot')
    args = parser.parse_args()
    e = args.evidence_dir.resolve()
    if not e.is_relative_to(ROOT / 'out/reports') or e.exists():
        raise ValueError('Use a new evidence directory')
    cfg = json.loads(args.settings.read_text('utf8'))
    base = 'http://127.0.0.1:' + str(int(cfg['http']))

    def get(path):
        with urllib.request.urlopen(base + path, timeout=30) as response:
            return json.load(response)

    assert get('/api/storefront/config')['deploymentMode'] == 'demo'
    variants = []
    for page in range(10):
        batch = get('/api/products?sort=price_asc&size=100&page=' + str(page))['items']
        variants += batch
        if len(batch) < 100:
            break
    by_sku = {v['sku']: v for v in variants}
    snapshot_bytes = (ROOT / 'data/catalog/techzone-crawled-v1-snapshot.json').read_bytes()
    snapshot_doc = json.loads(snapshot_bytes)
    expected_total = len(snapshot_doc['items'])
    assert len(variants) == len(by_sku) == expected_total == 292, (len(variants), expected_total)

    details_by_pid = {}
    for pid in sorted({v['product']['productId'] for v in variants}):
        details_by_pid[pid] = get('/api/products/' + str(pid))

    rows = []
    reviewed = {(f['sku'], f['key']): f for version in (1,2) for f in json.loads(
        (ROOT / f'data/demo/compatibility-review-v{version}.json').read_text('utf8'))['facts']}
    for v in variants:
        detail = details_by_pid[v['product']['productId']]
        sources = [s for s in detail['sources'] if s['variantId'] == v['variantId']]
        assert sources and all(
            s['sourceKey'] == 'TECHZONE_TGDD_V1' and s['sourceUrl'].startswith('https://www.thegioididong.com/')
            for s in sources
        ), (v['sku'], sources)

        specs = {s['key']: s for s in v['specifications'] if s['value'].strip()}
        cat = v['product']['category']
        attrs = v['product'].get('attributes') or {}
        req = MONITOR_REQUIRED if (cat == 'Peripheral' and attrs.get('peripheralType') == 'Monitor') else REQUIRED[cat]
        missing = [k for k in req if k not in specs]
        assert not missing, (v['sku'], missing)
        assert attrs, (v['sku'], 'empty subtype attributes')
        for s in v['specifications']:
            assert s['source'] == 'TECHZONE_TGDD_V1', (v['sku'], s['key'], s['source'])
            expected = reviewed.get((v['sku'], s['key']))
            if expected:
                assert (s['value'], s['unit'], s['verified']) == (expected['value'], expected['unit'], True), (v['sku'], s['key'])
            else:
                assert s['verified'] is False, (v['sku'], s['key'], 'Unattested crawled spec must stay unverified')
        rows.append(dict(
            sku=v['sku'], variantId=v['variantId'], category=cat,
            sourceUrl=sources[0]['sourceUrl'],
            requiredFields=len(req), totalSpecs=len(specs), missingFields=missing, status='PASS',
        ))

    e.mkdir(parents=True)
    result = dict(
        status='PASS', variants=len(variants), products=len(details_by_pid),
        allFromTheGioiDiDong=True, missingRequiredFields=0,
        snapshotSha256=hashlib.sha256(snapshot_bytes).hexdigest(), items=rows,
    )
    (e / 'results.json').write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding='utf8')

    if args.filters:
        available = {}
        for d in details_by_pid.values():
            for row in d['availability']:
                available[row['variantId']] = row['sellableQuantity']
        cases = []
        for category in sorted({v['product']['category'] for v in variants}):
            cases.append(dict(category=category))
        for brand in sorted({v['product']['brand'] for v in variants}):
            cases.append(dict(brand=brand))
        prices = sorted(Decimal(str(v['effectivePrice'])) for v in variants)
        for offset in (0, len(prices) // 4, len(prices) // 2, len(prices) - 1):
            value = str(prices[offset])
            cases.extend([dict(minPrice=value, maxPrice=value), dict(minPrice=value), dict(maxPrice=value)])
        cases.extend([
            dict(ramMin='16 GB'), dict(ramMin='32 GB', storageMin='1 TB'), dict(storageMin='512 GB'),
            dict(inStock='true'), dict(inStock='false'),
            dict(category='Computer', ramMin='16 GB', storageMin='512 GB', inStock='true'),
            dict(category='Smartphone', maxPrice='20000000', spec='PANEL_TYPE=OLED'),
            dict(spec=['PANEL_TYPE=IPS', 'REFRESH_RATE=60']),
            dict(brand='brand-that-is-not-in-the-catalog'),
        ])

        def capacity(value):
            return Decimal(value.split()[0]) * (1000 if value.upper().endswith('TB') else 1)

        def eligible(v, filters):
            specs = {s['key']: s for s in v['specifications']}
            price = Decimal(str(v['effectivePrice']))
            for key, value in filters.items():
                if key in ('category', 'brand') and v['product'][key].casefold() != value.casefold():
                    return False
                if key == 'minPrice' and price < Decimal(value):
                    return False
                if key == 'maxPrice' and price > Decimal(value):
                    return False
                if key == 'inStock' and value == 'true' and available[v['variantId']] <= 0:
                    return False
                if key in ('ramMin', 'storageMin'):
                    s = specs.get('RAM' if key == 'ramMin' else 'STORAGE')
                    try:
                        if not s or s['unit'] != 'GB' or Decimal(s['value']) < capacity(value):
                            return False
                    except InvalidOperation:
                        return False
                if key == 'spec':
                    for expression in value if isinstance(value, list) else [value]:
                        k, wanted = expression.split('=', 1)
                        if specs.get(k, {}).get('value', '').casefold() != wanted.casefold():
                            return False
            return True

        checked = []
        for filters in cases:
            expected = [v for v in variants if eligible(v, filters)]
            for sort in ('price_asc', 'price_desc'):
                wanted = sorted(expected, key=lambda v: ((1 if sort == 'price_asc' else -1) * Decimal(str(v['effectivePrice'])), v['variantId']))
                actual = []
                page = 0
                while True:
                    response = get('/api/products?' + urlencode(dict(filters, sort=sort, size=25, page=page), doseq=True))
                    assert response['total'] == len(wanted), (filters, sort, response['total'], len(wanted))
                    actual.extend(v['variantId'] for v in response['items'])
                    if len(response['items']) < 25:
                        break
                    page += 1
                assert actual == [v['variantId'] for v in wanted], (filters, sort, actual)
                checked.append(dict(filters=filters, sort=sort, total=len(wanted), pages=page + 1, status='PASS'))
        (e / 'filters.json').write_text(json.dumps(dict(status='PASS', cases=checked, catalogSku=len(variants)), ensure_ascii=False, indent=2), encoding='utf8')
        print('PASS', len(checked), 'filter/sort/page combinations against all', len(variants), 'TGDD SKU')
    print('PASS', len(variants), 'SKU; 100% sourced from thegioididong.com with complete specifications and subtypes')


if __name__ == '__main__':
    main()
