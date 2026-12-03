"""Audit all visible SKU information, TGDD provenance and browser presentation, without checkout/data writes."""
from pathlib import Path
import argparse, collections, concurrent.futures, json, os, urllib.request

ROOT = Path(__file__).resolve().parents[1]
os.environ['PLAYWRIGHT_BROWSERS_PATH'] = str(ROOT / 'out/playwright-browsers')
from playwright.sync_api import sync_playwright, expect


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--evidence-dir', type=Path, required=True)
    a = p.parse_args()
    e = a.evidence_dir.resolve()
    if not e.is_relative_to(ROOT / 'out/reports') or e.exists():
        raise ValueError('Use a NEW evidence directory')
    e.mkdir(parents=True)
    settings = json.loads((ROOT / 'out/demo/settings.json').read_text('utf8'))
    base = f"http://localhost:{settings['http']}"

    def get(path):
        with urllib.request.urlopen(base.replace('localhost', '127.0.0.1') + path, timeout=30) as response:
            return json.load(response)

    variants = []
    page = 0
    while True:
        result = get(f'/api/products?sort=price_asc&size=100&page={page}')
        variants += result['items']
        if len(result['items']) < 100:
            break
        page += 1
    assert len(variants) == 292 and len({v['variantId'] for v in variants}) == 292, len(variants)
    ids = sorted({v['product']['productId'] for v in variants})
    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
        details = list(pool.map(lambda id: get('/api/products/' + str(id)), ids))
    by_id = {d['product']['productId']: d for d in details}
    summary = []
    missing = collections.Counter()
    with_images = []
    required = {
        'Computer': ['CPU', 'RAM', 'STORAGE', 'DISPLAY_SIZE', 'DISPLAY_RESOLUTION', 'OS', 'WEIGHT'],
        'Smartphone': ['SOC', 'RAM', 'STORAGE', 'DISPLAY_SIZE', 'DISPLAY_RESOLUTION', 'OS', 'BATTERY', 'CAMERA_REAR', 'CAMERA_FRONT', 'WEIGHT'],
        'Peripheral': ['CONNECTOR'],
        'MobileAccessory': ['MODEL'],
    }
    for v in variants:
        product = v['product']
        d = by_id[product['productId']]
        sources = [s for s in d['sources'] if s['variantId'] == v['variantId']]
        assert sources and all(
            s['sourceKey'] == 'TECHZONE_TGDD_V1' and s['sourceUrl'].startswith('https://www.thegioididong.com/')
            for s in sources
        ), (v['sku'], sources)
        specs = {s['key']: s for s in v['specifications'] if s['value'].strip()}
        assert product['name'].strip() and product['brand'].strip() and product['description'].strip()
        assert v['effectivePrice'] > 0 and v['warrantyMonths'] > 0 and v['sku'].strip()
        assert any(q['variantId'] == v['variantId'] and q['sellableQuantity'] >= 0 for q in d['availability'])
        images = [i for i in d['images'] if i['variantId'] == v['variantId']]
        for i in images:
            assert i['attribution'] and i['licenseUrl'].startswith('https://www.thegioididong.com/') and i['sourceUrl'].startswith('https://www.thegioididong.com/')
        if images:
            with_images.append(v['sku'])
        expected = required[product['category']]
        if product['category'] == 'Peripheral' and ('DISPLAY_SIZE' in specs or product.get('attributes', {}).get('peripheralType') == 'Monitor'):
            expected = ['DISPLAY_SIZE', 'DISPLAY_RESOLUTION', 'REFRESH_RATE', 'PANEL_TYPE', 'PORTS', 'RESPONSE_TIME']
        absent = [key for key in expected if key not in specs]
        for key in absent:
            missing[product['category'] + ':' + key] += 1
        assert product.get('attributes'), (v['sku'], 'missing subtype attributes')
        summary.append(dict(
            variantId=v['variantId'], sku=v['sku'], name=product['name'], category=product['category'],
            sourceUrl=sources[0]['sourceUrl'],
            specificationCount=len(specs), licensedImages=len(images), missingDetailFields=absent,
            attributes=product.get('attributes', {}),
        ))

    assert not missing, dict(missing)
    assert len(with_images) == len(variants) == 292, (len(with_images), len(variants))
    facts = dict(
        visibleSku=len(variants), visibleProducts=len(details), allFromTheGioiDiDong=True,
        descriptionCoverage=len(variants), licensedPhotoSku=len(with_images), illustrationOnlySku=0,
        minimumCommercialFieldsComplete=True, missingDetailFieldCounts=dict(missing), skus=summary,
    )
    (e / 'catalog-information.json').write_text(json.dumps(facts, ensure_ascii=False, indent=2), encoding='utf8')

    rows = []
    errors = []
    with sync_playwright() as pw:
        browser = pw.chromium.launch()
        ctx = browser.new_context(viewport=dict(width=1440, height=1000))
        page = ctx.new_page()
        page.on('pageerror', lambda error: errors.append(str(error)))
        page.goto(base)
        expect(page.locator('#catalog')).to_have_attribute('aria-busy', 'false', timeout=65000)

        def check(name, fn):
            try:
                fn()
                rows.append(dict(name=name, status='PASS'))
                print('PASS ' + name, flush=True)
            except Exception as error:
                rows.append(dict(name=name, status='FAIL', error=str(error)))
                page.screenshot(path=str(e / 'failure.png'), full_page=True)
                raise
            finally:
                (e / 'browser.json').write_text(json.dumps(dict(cases=rows, pageErrors=errors), ensure_ascii=False, indent=2), encoding='utf8')

        def query(text):
            page.locator('#query').fill(text)
            page.locator('#searchForm').evaluate('(f)=>f.requestSubmit()')
            expect(page.locator('#catalog')).to_have_attribute('aria-busy', 'false', timeout=65000)

        def open_sku(sku):
            query(sku)
            page.locator('.product-card').first.get_by_role('button', name='Xem chi tiết').click()
            expect(page.locator('#detailVariant')).to_be_visible()

        def close():
            page.get_by_role('button', name='Đóng chi tiết', exact=True).click()
            expect(page.locator('#productModal')).not_to_be_visible()

        def clean_copy():
            expect(page.locator('#environment')).not_to_be_visible()
            text = page.locator('body').inner_text()
            for banned in ['DEMO ĐỒ ÁN', 'Không chuyển tiền thật', 'Email lưu tại inbox local', 'Đang sử dụng gateway thanh toán test', 'Nguồn tham chiếu sản phẩm', 'Nguồn ảnh']:
                assert banned not in text
            page.screenshot(path=str(e / 'catalog.png'), full_page=True)
        check('Customer-facing demo/test banner and annotations removed', clean_copy)

        def crawled_categories():
            for cat_label, prefix in [('Computer', 'TZ-CMP-'), ('Smartphone', 'TZ-PHO-'), ('Peripheral', 'TZ-MON-'), ('MobileAccessory', 'TZ-PWB-')]:
                sku = next(v['sku'] for v in variants if v['sku'].startswith(prefix) and v['sku'] not in ('TZ-CMP-5EC1B11CF6', 'TZ-CMP-127260F596', 'TZ-PHO-5B50B48FB9'))
                open_sku(sku)
                expect(page.locator('.detail-photo')).to_be_visible()
                assert 'Nguồn tham chiếu sản phẩm' not in page.locator('#productModalBody').inner_text()
                expect(page.locator('.spec-table tbody tr').first).to_be_visible()
                for banned in ('Đã xác minh', 'Có thông tin', 'Thế Giới Di Động', 'Nguồn dữ liệu', 'Thu thập:'):
                    expect(page.locator('#productModalBody')).not_to_contain_text(banned)
                expect(page.locator('.spec-table .spec-source, .spec-table .verification.unverified')).to_have_count(0)
                expect(page.locator('.spec-table .verification')).to_have_count(0)
                page.screenshot(path=str(e / f'detail-{cat_label.lower()}.png'), full_page=True)
                close()
        check('All 4 TGDD categories render photos and concise specifications without repeated metadata', crawled_categories)

        def multi_variant_product():
            open_sku('TZ-PHO-5B50B48FB9')
            expect(page.locator('.product-facts')).to_contain_text('iOS')
            expect(page.locator('#detailVariant option')).to_have_count(2)
            close()
        check('TGDD multi-variant product renders subtype facts and configuration selector', multi_variant_product)

        def responsive():
            for width in (768, 390, 360):
                page.set_viewport_size(dict(width=width, height=844))
                page.wait_for_timeout(120)
                assert page.evaluate('document.documentElement.scrollWidth<=innerWidth')
            page.screenshot(path=str(e / 'mobile.png'), full_page=True)
            assert not errors, errors
        check('Tablet/mobile and no uncaught browser exceptions', responsive)
        browser.close()

    print(json.dumps(dict(skus=len(variants), photos=len(with_images), allFromTgdd=True, missingDetailFields=0, browserPassed=len(rows)), ensure_ascii=True))


if __name__ == '__main__':
    main()
