"""Read-only storefront proof of concise technical tables without repeated source metadata."""
from pathlib import Path
import argparse, json, os

ROOT = Path(__file__).resolve().parents[1]
os.environ['PLAYWRIGHT_BROWSERS_PATH'] = str(ROOT / 'out/playwright-browsers')
from playwright.sync_api import sync_playwright, expect


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--evidence-dir', type=Path, required=True)
    a = p.parse_args()
    e = a.evidence_dir.resolve()
    if not e.is_relative_to(ROOT / 'out/reports') or e.exists():
        raise ValueError('Use a new evidence directory')
    e.mkdir(parents=True)
    cfg = json.loads((ROOT / 'out/demo/settings.json').read_text('utf8'))
    base = 'http://localhost:' + str(cfg['http'])
    crawled = json.loads((ROOT / 'data/catalog/techzone-crawled-v1-snapshot.json').read_text('utf8'))['items']
    sample_skus = []
    for sub in ('laptop', 'smartphone', 'monitor', 'mouse', 'keyboard', 'powerbank', 'charger', 'cable'):
        sample_skus.append(next(i['sku'] for i in crawled if i['sourceMetadata'].get('sourceCategory') == sub))
    rows = []
    errors = []
    with sync_playwright() as pw:
        browser = pw.chromium.launch()
        page = browser.new_page(reduced_motion='reduce')
        page.on('pageerror', lambda err: errors.append(str(err)))
        try:
            page.goto(base)
            expect(page.locator('#catalog')).to_have_attribute('aria-busy', 'false', timeout=65000)
            for sku in sample_skus:
                page.locator('#query').fill(sku)
                page.locator('#searchForm').evaluate('(f)=>f.requestSubmit()')
                expect(page.locator('#catalog')).to_have_attribute('aria-busy', 'false', timeout=65000)
                page.locator('.product-card').first.get_by_role('button', name='Xem chi tiết').click()
                expect(page.locator('#detailVariant')).to_be_visible()
                table = page.locator('#productModalBody .spec-table')
                expect(table).to_be_visible()
                expect(table.locator('tbody tr').first).to_be_visible()
                expect(table.locator('.verification, .spec-source')).to_have_count(0)
                text = page.locator('#productModalBody').inner_text()
                for banned in ('Đã xác minh', 'Có thông tin', 'Thế Giới Di Động', 'Nguồn dữ liệu', 'Thu thập:', 'Chưa xác minh', 'Dữ liệu mẫu', 'TECHZONE_TGDD_V1', 'Nguồn tham chiếu sản phẩm'):
                    assert banned not in text, banned
                page.screenshot(path=str(e / (sku + '.png')), full_page=True)
                table.screenshot(path=str(e / (sku + '-specifications.png')))
                rows.append(dict(sku=sku, status='PASS', conciseSpecifications=True, repeatedMetadataShown=False))
                page.get_by_role('button', name='Đóng chi tiết', exact=True).click()
                expect(page.locator('#productModal')).not_to_be_visible()
            for sku in sample_skus[:2]:
                page.locator('#query').fill(sku)
                page.locator('#searchForm').evaluate('(f)=>f.requestSubmit()')
                expect(page.locator('#catalog')).to_have_attribute('aria-busy', 'false', timeout=65000)
                page.locator('.product-card [data-compare-id]').first.check()
            page.locator('#compareButton').click()
            comparison = page.locator('#comparisonContent .compare-table')
            expect(comparison).to_be_visible()
            expect(comparison.locator('.verification, .spec-source')).to_have_count(0)
            for banned in ('Đã xác minh', 'Có thông tin', 'Thế Giới Di Động', 'Nguồn dữ liệu', 'Thu thập:'):
                expect(comparison).not_to_contain_text(banned)
            page.screenshot(path=str(e / 'comparison.png'), full_page=True)
            comparison.screenshot(path=str(e / 'comparison-table.png'))
            rows.append(dict(name='comparison', status='PASS', repeatedMetadataShown=False))
            page.get_by_role('button', name='Đóng so sánh', exact=True).click()
            expect(page.locator('#compareModal')).not_to_be_visible()
            page.set_viewport_size(dict(width=390, height=844))
            page.locator('.product-card').first.get_by_role('button', name='Xem chi tiết').click()
            expect(page.locator('#detailVariant')).to_be_visible()
            assert page.evaluate('document.documentElement.scrollWidth<=innerWidth')
            page.screenshot(path=str(e / 'mobile.png'), full_page=True)
            assert not errors, errors
        finally:
            (e / 'results.json').write_text(json.dumps(dict(cases=rows, pageErrors=errors), ensure_ascii=False, indent=2), encoding='utf8')
            browser.close()
    print('PASS concise technical tables for', len(sample_skus), 'SKU across all 8 subkinds, comparison and mobile')


if __name__ == '__main__':
    main()
