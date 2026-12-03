"""UC12 browser regression on the driver's isolated fixture database only."""
import json, os, re
from runtime import ROOT, sql
from api_probes import customer, call

E = globals().get('EVIDENCE', ROOT / 'out/reports/frontend')
BASE = globals().get('BASE_URL', 'http://localhost:18080')
os.environ['PLAYWRIGHT_BROWSERS_PATH'] = str(ROOT / 'out/playwright-browsers')
from playwright.sync_api import sync_playwright, expect


def main():
    subject, _ = customer()
    assert call('/api/cart', subject=subject)[0] == 200
    rows, errors = [], []
    original = sql('select available_qty from inventory_balance where inventory_balance_id=6004')
    rule = int(sql("select nextval('techzone_id_seq')"))
    sql('update inventory_balance set available_qty=100 where inventory_balance_id=6004')
    with sync_playwright() as pw:
        browser = pw.chromium.launch()
        page = browser.new_page(viewport=dict(width=1280, height=960), reduced_motion='reduce')
        page.on('pageerror', lambda err: errors.append(str(err)))
        held = []
        try:
            page.goto(BASE)
            expect(page.locator('#catalog')).to_have_attribute('aria-busy', 'false', timeout=65000)
            page.locator('#authButton').click()
            page.locator('#credential').fill(subject)
            page.locator('#authForm').evaluate('(f)=>f.requestSubmit()')
            expect(page.locator('#authModal')).not_to_be_visible()
            page.locator('#query').fill('TZ-ATLAS-16-512')
            page.locator('#searchForm').evaluate('(f)=>f.requestSubmit()')
            expect(page.locator('#catalog')).to_have_attribute('aria-busy', 'false', timeout=65000)
            page.locator('[data-variant-id="3001"]').get_by_role('button', name='Xem chi tiết').click()
            accessory = page.locator('#productModalBody .recommendation-card')
            expect(accessory).to_have_count(1)
            expect(accessory).to_contain_text('Power Delivery')
            expect(page.locator('#productModalBody .verification')).to_have_count(0)
            accessory.locator('.recommendation-title').click()
            expect(page.locator('#detailVariant')).to_have_value('3004')
            expect(page.locator('#productModalTitle')).to_have_text('Orbit USB-C Dock')
            assert page.locator('#productModalBody').evaluate('(body)=>body.scrollTop<=1')
            expect(page.locator('#cartCount')).to_have_text('0')
            page.get_by_role('button',name='Đóng chi tiết',exact=True).click()
            expect(page.locator('#productModal')).not_to_be_visible()
            page.locator('[data-variant-id="3001"]').get_by_role('button',name='Xem chi tiết').click()
            accessory.locator('.recommendation-media').click()
            expect(page.locator('#detailVariant')).to_have_value('3004')
            expect(page.locator('#cartCount')).to_have_text('0')
            rows.append(dict(name='Recommendation image/title opens the exact SKU at the top without a cart mutation',status='PASS'))
            page.get_by_role('button',name='Đóng chi tiết',exact=True).click()
            expect(page.locator('#productModal')).not_to_be_visible()
            page.locator('[data-variant-id="3001"]').get_by_role('button',name='Xem chi tiết').click()
            page.locator('#productModalBody .btn-accent').click()
            expect(page.locator('#cartCount')).to_have_text('1')
            requests = []
            page.on('request', lambda r: requests.append(r.post_data_json) if r.method == 'POST' and r.url.endswith('/api/cart/items') else None)
            accessory.get_by_role('button', name='Thêm phụ kiện').evaluate('(b)=>{b.click();b.click()}')
            expect(page.locator('#cartCount')).to_have_text('2')
            assert len([r for r in requests if r['variantId'] == 3004]) == 1, requests
            rows.append(dict(name='Reviewed accessory reason and one add on double click', status='PASS'))
            page.get_by_role('button', name='Đóng chi tiết', exact=True).click()
            expect(page.locator('#productModal')).not_to_be_visible()

            assert call('/api/cart/items', 'POST', dict(variantId=3003, quantity=1), subject)[0] == 200
            sql(f"insert into compatibility_rule values ({rule},false,'USB_C_DOCK','Cart-context rejection',now(),3003,3004)")
            page.locator('header a[href="#cart"]').click()
            expect(page.locator('#cartPrimary')).to_be_visible()
            page.locator('#cartPrimary').select_option('3001')
            expect(page.locator('#cartContent')).to_contain_text('Chưa có phụ kiện đủ điều kiện cho cấu hình này.')
            expect(page.locator('#cartContent .recommendation-card')).to_have_count(0)
            rows.append(dict(name='Cart-wide rejected pair hides publicly approved accessory', status='PASS'))
            sql(f'delete from compatibility_rule where rule_id={rule}')

            def hold(route):
                if '/3001/' in route.request.url:
                    held.append((route, route.fetch()))
                else:
                    route.continue_()

            page.route('**/recommendations?context=cart*', hold)
            page.locator('#cartPrimary').select_option('3004')
            expect(page.locator('#cartContent')).to_contain_text('Chưa có phụ kiện đủ điều kiện cho cấu hình này.')
            page.locator('#cartPrimary').select_option('3001')
            page.wait_for_function("document.querySelector('[aria-label=\"Phụ kiện trong ngữ cảnh giỏ hàng\"]').textContent.includes('Đang tìm')")
            for _ in range(100):
                if held:
                    break
                page.wait_for_timeout(20)
            assert held
            page.locator('#cartPrimary').select_option('3004')
            expect(page.locator('#cartContent')).to_contain_text('Chưa có phụ kiện đủ điều kiện cho cấu hình này.')
            route, response = held.pop()
            route.fulfill(response=response)
            page.wait_for_timeout(150)
            expect(page.locator('#cartContent .recommendation-card')).to_have_count(0)
            expect(page.locator('#cartContent')).to_contain_text('Chưa có phụ kiện đủ điều kiện cho cấu hình này.')
            page.unroute('**/recommendations?context=cart*', hold)
            rows.append(dict(name='Late recommendation response cannot replace the newly selected primary', status='PASS'))

            sql(f"update shopping_cart set cart_status='CHECKOUT_PENDING' where customer_id=(select user_id from user_account where auth_subject='{subject}')")
            page.locator('#cartContent').get_by_role('button', name='Tải lại', exact=True).click()
            expect(page.locator('#cartContent .recommendation-card').get_by_role('button', name='Thêm phụ kiện')).to_be_disabled()
            rows.append(dict(name='Locked checkout cart keeps accessory mutation disabled', status='PASS'))
            page.locator('a.brand').first.click()
            page.locator('#query').fill('TZ-ATLAS-32-1TB')
            page.locator('#searchForm').evaluate('(f)=>f.requestSubmit()')
            expect(page.locator('#catalog')).to_have_attribute('aria-busy', 'false', timeout=65000)
            page.locator('.product-card').first.get_by_role('button',name='Xem chi tiết').click()
            recommendations=page.locator('#productModalBody [aria-label="Phụ kiện tương thích"]')
            expect(recommendations).to_have_class(re.compile(r'\bd-none\b'))
            expect(page.locator('#productModalBody')).not_to_contain_text('Chưa có phụ kiện đủ điều kiện')
            page.locator('#detailVariant').select_option('3001')
            expect(recommendations).not_to_have_class(re.compile(r'\bd-none\b'))
            expect(recommendations.locator('.recommendation-card')).to_have_count(1)
            rows.append(dict(name='Public empty recommendation section hides and restores after SKU selection',status='PASS'))
            page.get_by_role('button',name='Đóng chi tiết',exact=True).click()
            expect(page.locator('#productModal')).not_to_be_visible()
            page.locator('header a[href="#cart"]').click()
            expect(page.locator('#cartPrimary')).to_be_visible()
            page.set_viewport_size(dict(width=390, height=844))
            assert page.evaluate('document.documentElement.scrollWidth<=innerWidth')
            page.screenshot(path=str(E / 'uc12-cart-mobile.png'), full_page=True)
            page.locator('#cartContent .recommendation-media').first.click()
            expect(page.locator('#detailVariant')).to_have_value('3004')
            expect(page.locator('#productModalTitle')).to_have_text('Orbit USB-C Dock')
            rows.append(dict(name='Cart recommendation opens product detail on mobile',status='PASS'))
            assert not errors, errors
        finally:
            for route, response in held:
                route.fulfill(response=response)
            sql(f'delete from compatibility_rule where rule_id={rule}')
            sql(f"update shopping_cart set cart_status='OPEN' where customer_id=(select user_id from user_account where auth_subject='{subject}')")
            sql('update inventory_balance set available_qty=' + original + ' where inventory_balance_id=6004')
            (E / 'browser-uc12-results.json').write_text(json.dumps(dict(cases=rows, pageErrors=errors), ensure_ascii=False, indent=2), encoding='utf8')
            browser.close()
    print('PASS UC12 browser:', len(rows), 'groups')


if __name__ == '__main__':
    main()
