"""Read-only storefront proof of completed technical tables and neutral known labels."""
from pathlib import Path
import argparse,json,os

ROOT=Path(__file__).resolve().parents[1]
os.environ['PLAYWRIGHT_BROWSERS_PATH']=str(ROOT/'out/playwright-browsers')
from playwright.sync_api import sync_playwright,expect


def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--evidence-dir',type=Path,required=True);a=p.parse_args()
    e=a.evidence_dir.resolve()
    if not e.is_relative_to(ROOT/'out/reports') or e.exists():raise ValueError('Use a new evidence directory')
    e.mkdir(parents=True);cfg=json.loads((ROOT/'out/demo/settings.json').read_text('utf8'));base='http://localhost:'+str(cfg['http'])
    manifest=json.loads((ROOT/'data/demo/specifications-v1.json').read_text('utf8'))
    sample=[i for i in manifest['items'] if not i['sku'].startswith('TZ-TA-')]
    sample += [next(i for i in manifest['items'] if i['sku']=='TZ-TA-PER-826C80385A'),
               next(i for i in manifest['items'] if i['sku']=='TZ-TA-PER-B73A73A23A')]
    rows=[];errors=[]
    with sync_playwright() as pw:
        browser=pw.chromium.launch();page=browser.new_page(reduced_motion='reduce');page.on('pageerror',lambda err:errors.append(str(err)))
        try:
            page.goto(base);expect(page.locator('#catalog')).to_have_attribute('aria-busy','false',timeout=65000)
            for item in sample:
                page.locator('#query').fill(item['sku']);page.locator('#searchForm').evaluate('(f)=>f.requestSubmit()')
                expect(page.locator('#catalog')).to_have_attribute('aria-busy','false',timeout=65000)
                page.locator('.product-card').first.get_by_role('button',name='Xem chi tiết').click()
                expect(page.locator('#detailVariant')).to_be_visible()
                table=page.locator('#productModalBody .spec-table');expect(table).to_be_visible()
                for value in table.locator('.verification.unverified').all_text_contents():assert value=='Có thông tin',value
                text=page.locator('#productModalBody').inner_text()
                assert 'Chưa xác minh' not in text and 'Dữ liệu mẫu' not in text and 'TECHZONE_CONFIGURATION_V1' not in text
                assert table.locator('.verification.unverified').count()>0
                if item['sku']=='TZ-ATLAS-16-512':
                    expect(table).to_contain_text('2880x1800');expect(table).to_contain_text('1350')
                if item['sku']=='TZ-NOVA-X-256':
                    expect(table).to_contain_text('Snapdragon');expect(table).to_contain_text('5000')
                if item['sku'].endswith('-A') or item['sku'] in ('TZ-ATLAS-16-512','TZ-NOVA-X-256'):
                    page.screenshot(path=str(e/(item['sku']+'.png')),full_page=True)
                rows.append(dict(sku=item['sku'],status='PASS',neutralLabel=True,sourceShownWithoutInternalKey=True))
                page.get_by_role('button',name='Đóng chi tiết',exact=True).click();expect(page.locator('#productModal')).not_to_be_visible()
            page.set_viewport_size(dict(width=390,height=844));page.locator('.product-card').first.get_by_role('button',name='Xem chi tiết').click()
            expect(page.locator('#detailVariant')).to_be_visible();assert page.evaluate('document.documentElement.scrollWidth<=innerWidth')
            page.screenshot(path=str(e/'mobile.png'),full_page=True);assert not errors,errors
        finally:
            (e/'results.json').write_text(json.dumps(dict(cases=rows,pageErrors=errors),ensure_ascii=False,indent=2),encoding='utf8');browser.close()
    print('PASS completed technical tables/neutral labels for',len(rows),'SKU and mobile')


if __name__=='__main__':main()
