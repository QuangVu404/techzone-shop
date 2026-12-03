"""Dismiss during a visible Bootstrap opening transition, then reopen safely."""
from pathlib import Path
import json,os
ROOT=Path(__file__).resolve().parents[2]
E=globals().get('EVIDENCE',ROOT/'out/reports/frontend')
BASE=globals().get('BASE_URL','http://localhost:18080')
os.environ['PLAYWRIGHT_BROWSERS_PATH']=str(ROOT/'out/playwright-browsers')
from playwright.sync_api import sync_playwright,expect

rows=[];errors=[];E.mkdir(parents=True,exist_ok=True)
with sync_playwright() as p:
    browser=p.chromium.launch();page=browser.new_page(reduced_motion='no-preference')
    page.on('pageerror',lambda error:errors.append(str(error)))
    try:
        page.goto(BASE);expect(page.locator('#catalog')).to_have_attribute('aria-busy','false',timeout=65000)
        page.locator('#query').fill('Atlas');page.locator('#searchForm').evaluate('(f)=>f.requestSubmit()')
        expect(page.locator('#catalog')).to_have_attribute('aria-busy','false',timeout=65000)
        for vid in (3001,3002):page.locator(f'[data-variant-id="{vid}"] [data-compare-id]').check()
        page.add_style_tag(content='.modal.fade .modal-dialog{transition:transform 2s linear!important}')
        for modal_id,trigger in [('productModal','[data-variant-id="3001"] .detail-button'),
                                 ('compareModal','#compareButton'),('authModal','#authButton')]:
            # Product uses its accessible button text rather than a CSS implementation detail.
            opener=page.locator('[data-variant-id="3001"]').get_by_role('button',name='Xem chi tiết') if modal_id=='productModal' else page.locator(trigger)
            name=modal_id+' closes while opening and reopens without a stale callback'
            try:
                opener.click()
                page.wait_for_function('(id)=>document.getElementById(id).classList.contains("show")',arg=modal_id)
                page.locator('#'+modal_id+' [data-bs-dismiss="modal"]').evaluate('(b)=>b.click()')
                expect(page.locator('#'+modal_id)).not_to_be_visible(timeout=7000)
                expect(page.locator('.modal-backdrop')).to_have_count(0)
                assert not page.locator('body').evaluate('(b)=>b.classList.contains("modal-open")')
                opener.click();page.wait_for_timeout(2600);expect(page.locator('#'+modal_id)).to_be_visible()
                page.locator('#'+modal_id+' [data-bs-dismiss="modal"]').click()
                expect(page.locator('#'+modal_id)).not_to_be_visible(timeout=7000)
                rows.append(dict(name=name,status='PASS'))
            except Exception as error:
                rows.append(dict(name=name,status='FAIL',error=str(error)))
                page.screenshot(path=str(E/'dialog-opening-failure.png'),full_page=True);raise
        assert not errors,errors
    finally:
        (E/'browser-dialog-results.json').write_text(json.dumps(dict(cases=rows,pageErrors=errors),ensure_ascii=False,indent=2),encoding='utf8')
        browser.close()
print('Dialog opening regression PASS:',len(rows))
