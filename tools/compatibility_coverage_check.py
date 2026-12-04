"""Check reviewed UC12 coverage against the live DEMO API and browser, without cart writes."""
from pathlib import Path
import argparse, collections, concurrent.futures, hashlib, json, os, re, urllib.request

ROOT = Path(__file__).resolve().parents[1]
os.environ['PLAYWRIGHT_BROWSERS_PATH'] = str(ROOT / 'out/playwright-browsers')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--settings', type=Path, default=ROOT / 'out/demo/settings.json')
    parser.add_argument('--evidence-dir', type=Path, required=True)
    parser.add_argument('--workers', type=int, default=1, choices=range(1,9),
                        help='AI availability proof defaults to one request at a time; higher values stress the bounded CPU encoder and may correctly fall back')
    args = parser.parse_args()
    evidence = args.evidence_dir.resolve()
    if not evidence.is_relative_to(ROOT / 'out/reports') or evidence.exists():
        raise ValueError('Use a new evidence directory under out/reports')
    evidence.mkdir(parents=True)
    settings = json.loads(args.settings.read_text('utf8'))
    base = 'http://localhost:' + str(settings['http'])
    api_base = 'http://127.0.0.1:' + str(settings['http'])

    def get(path):
        with urllib.request.urlopen(api_base + path, timeout=60) as response:
            return json.load(response)

    assert get('/api/storefront/config')['deploymentMode'] == 'demo'
    expected = collections.defaultdict(set)
    for version in (1, 2):
        review = json.loads((ROOT / f'data/demo/compatibility-review-v{version}.json').read_text('utf8'))
        for rule in review['rules']:
            expected[rule['primarySku']].add(rule['accessorySku'])
    variants = []
    for page in range(4):
        batch = get(f'/api/products?sort=price_asc&size=100&page={page}')['items']
        variants.extend(batch)
        if len(batch) < 100:
            break
    assert len(variants) == 292 and len({v['sku'] for v in variants}) == 292
    by_sku = {v['sku']: v for v in variants}

    def check(variant):
        result = get(f"/api/products/variants/{variant['variantId']}/recommendations?limit=50")
        actual = {item['sku'] for item in result['items']}
        assert result['strategy'] == ('RANKING' if result['items'] else 'RULES') and actual == expected[variant['sku']], (variant['sku'], result)
        assert all(item['verifiedAt'] and item['reason'] for item in result['items'])
        if result['items']:assert 'multilingual-e5-small@' in result['modelVersion']
        for item in result['items']:
            assert item['productId'] == by_sku[item['sku']]['product']['productId'], item
            assert item['image'] and item['image']['variantId'] == item['variantId'], item
            assert re.fullmatch(r'/catalog/licensed/[a-f0-9]{64}\.(jpg|png)', item['image']['imageUrl']), item
        if variant['product']['category'] in ('Computer', 'Smartphone'):
            assert len(actual) >= 2, variant['sku']
        return dict(sku=variant['sku'], category=variant['product']['category'], accessories=sorted(actual), images=[item['image'] for item in result['items']], status='PASS')

    with concurrent.futures.ThreadPoolExecutor(max_workers=args.workers) as pool:
        cases = list(pool.map(check, variants))
    counts = collections.Counter(row['category'] for row in cases if row['accessories'])
    assert counts == {'Computer': 75, 'Smartphone': 75}, counts
    assert sum(len(row['accessories']) for row in cases) == 576
    image_hashes = {i['imageUrl']: i['sha256'] for case in cases for i in case['images']}
    for url, expected_hash in image_hashes.items():
        with urllib.request.urlopen(api_base + url, timeout=30) as response:
            body = response.read(8 * 1024 * 1024 + 1)
            assert len(body) <= 8 * 1024 * 1024 and hashlib.sha256(body).hexdigest() == expected_hash, url
    (evidence / 'api.json').write_text(json.dumps(dict(cases=cases, coveredByCategory=dict(counts)), ensure_ascii=False, indent=2), encoding='utf8')

    from playwright.sync_api import sync_playwright, expect
    samples = {}
    for variant in variants:
        product = variant['product']
        if product['category'] in ('Computer', 'Smartphone'):
            samples.setdefault((product['category'], product['brand']), variant)
    samples = list(samples.values())
    samples.extend(next(v for v in variants if v['product']['category'] == cat) for cat in ('Peripheral', 'MobileAccessory'))
    rows, errors = [], []
    with sync_playwright() as pw:
        browser = pw.chromium.launch()
        page = browser.new_page(viewport=dict(width=1440, height=1000), reduced_motion='reduce')
        page.on('pageerror', lambda err: errors.append(str(err)))
        try:
            page.goto(base)
            expect(page.locator('#catalog')).to_have_attribute('aria-busy', 'false', timeout=65000)
            for variant in samples:
                sku = variant['sku']
                page.locator('#query').fill(sku)
                page.locator('#searchForm').evaluate('(f)=>f.requestSubmit()')
                expect(page.locator('#catalog')).to_have_attribute('aria-busy', 'false', timeout=65000)
                page.locator('.product-card').first.get_by_role('button', name='Xem chi tiết').click()
                section = page.locator('#productModalBody [aria-label="Phụ kiện tương thích"]')
                expect(page.locator('#productModalBody .verification')).to_have_count(0)
                expect(page.locator('#productModalBody')).not_to_contain_text('Đã xác minh')
                if expected[sku]:
                    expect(section.locator('.recommendation-card')).to_have_count(len(expected[sku]))
                    for accessory in expected[sku]:
                        expect(section).to_contain_text(accessory)
                    expect(section.locator('.recommendation-photo')).to_have_count(len(expected[sku]))
                    for photo in section.locator('.recommendation-photo').all():
                        photo.scroll_into_view_if_needed()
                        expect(photo).to_be_visible()
                        page.wait_for_function('(img)=>img.complete && img.naturalWidth>0', arg=photo.element_handle())
                    section.screenshot(path=str(evidence / (sku + '.png')))
                else:
                    expect(section).to_have_class(re.compile(r'\bd-none\b'))
                    expect(page.locator('#productModalBody')).not_to_contain_text('Chưa có phụ kiện đủ điều kiện')
                if variant['product']['category'] in ('Computer', 'Smartphone'):
                    page.set_viewport_size(dict(width=390, height=844))
                    assert page.evaluate('document.documentElement.scrollWidth<=innerWidth'), sku
                    expect(section.locator('.recommendation-card').first).to_be_visible()
                    page.set_viewport_size(dict(width=1440, height=1000))
                    card = section.locator('.recommendation-card').first
                    accessory_sku = card.locator('.sku').inner_text()
                    selected = by_sku[accessory_sku]
                    card.locator('.recommendation-media' if len(rows) % 2 == 0 else '.recommendation-title').click()
                    expect(page.locator('#detailVariant')).to_have_value(str(selected['variantId']))
                    expect(page.locator('#productModalTitle')).to_have_text(selected['product']['name'])
                    expect(page.locator('#productModalBody .verification')).to_have_count(0)
                    assert page.locator('#productModalBody').evaluate('(body)=>body.scrollTop<=1')
                rows.append(dict(sku=sku, status='PASS', count=len(expected[sku])))
                page.get_by_role('button', name='Đóng chi tiết', exact=True).click()
                expect(page.locator('#productModal')).not_to_be_visible()
            assert not errors, errors
        finally:
            (evidence / 'browser.json').write_text(json.dumps(dict(cases=rows, pageErrors=errors), ensure_ascii=False, indent=2), encoding='utf8')
            browser.close()
    print('PASS UC12: 150/150 primary SKUs, 576 reviewed pairs, 292 API checks,', len(rows), 'browser samples, mobile and hidden empty sections')


if __name__ == '__main__':
    main()
