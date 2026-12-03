"""Audit all visible SKU information and browser presentation, without checkout/data writes."""
from pathlib import Path
import argparse,collections,concurrent.futures,json,os,urllib.request

ROOT=Path(__file__).resolve().parents[1]
os.environ['PLAYWRIGHT_BROWSERS_PATH']=str(ROOT/'out/playwright-browsers')
from playwright.sync_api import sync_playwright,expect


def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--evidence-dir',type=Path,required=True);a=p.parse_args();e=a.evidence_dir.resolve()
    if not e.is_relative_to(ROOT/'out/reports') or e.exists():raise ValueError('Use a NEW evidence directory')
    e.mkdir(parents=True);settings=json.loads((ROOT/'out/demo/settings.json').read_text('utf8'));base=f"http://localhost:{settings['http']}"
    def get(path):
        with urllib.request.urlopen(base.replace('localhost','127.0.0.1')+path,timeout=30) as response:return json.load(response)
    variants=[];page=0
    while True:
        result=get(f'/api/products?sort=price_asc&size=100&page={page}');variants+=result['items']
        if len(result['items'])<100:break
        page+=1
    assert len(variants)==214 and len({v['variantId'] for v in variants})==214
    ids=sorted({v['product']['productId'] for v in variants})
    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:details=list(pool.map(lambda id:get('/api/products/'+str(id)),ids))
    by_id={d['product']['productId']:d for d in details};summary=[];missing=collections.Counter();with_images=[]
    required={'Computer':['CPU','RAM','STORAGE','DISPLAY_SIZE','DISPLAY_RESOLUTION','OS','WEIGHT'],
              'Smartphone':['SOC','RAM','STORAGE','DISPLAY_SIZE','DISPLAY_RESOLUTION','OS','BATTERY','CAMERA_REAR','CAMERA_FRONT','WEIGHT'],
              'Peripheral':['CONNECTOR'],'MobileAccessory':['MODEL']}
    for v in variants:
        product=v['product'];d=by_id[product['productId']];specs={s['key']:s for s in v['specifications'] if s['value'].strip()}
        assert product['name'].strip() and product['brand'].strip() and product['description'].strip()
        assert not product['description'].startswith(('Data from TechAPI:','Photo-model demo only.'))
        assert v['effectivePrice']>=0 and v['warrantyMonths']>=0 and v['sku'].strip()
        assert any(q['variantId']==v['variantId'] and q['sellableQuantity']>=0 for q in d['availability'])
        images=[i for i in d['images'] if i['variantId']==v['variantId']]
        for i in images:assert i['attribution'] and i['licenseUrl'] and i['sourceUrl']
        if images:with_images.append(v['sku'])
        expected=required[product['category']]
        if product['category']=='Peripheral':
            kind=product.get('attributes',{}).get('peripheralType')
            if kind=='PrivacyFilter':expected=['SUPPORTED_SCREEN_SIZE','SUPPORTED_ASPECT_RATIO']
            if kind=='MonitorArm':expected=['SUPPORTED_SCREEN_SIZE','VESA_MOUNT']
        if product['category']=='Peripheral' and ('DISPLAY_SIZE' in specs or product.get('attributes',{}).get('peripheralType')=='Monitor'):
            expected=['DISPLAY_SIZE','DISPLAY_RESOLUTION','REFRESH_RATE','PANEL_TYPE','PORTS','RESPONSE_TIME']
        absent=[key for key in expected if key not in specs]
        for key in absent:missing[product['category']+':'+key]+=1
        summary.append(dict(variantId=v['variantId'],sku=v['sku'],name=product['name'],category=product['category'],
                            specificationCount=len(specs),licensedImages=len(images),missingDetailFields=absent,
                            attributes=product.get('attributes',{})))
    facts=dict(visibleSku=len(variants),visibleProducts=len(details),descriptionCoverage=len(variants),
        licensedPhotoSku=len(with_images),illustrationOnlySku=len(variants)-len(with_images),
        minimumCommercialFieldsComplete=True,missingDetailFieldCounts=dict(missing),skus=summary,
        warning='Missing fields/illustrations are not technical facts. No claim of full source information or production image quality.')
    (e/'catalog-information.json').write_text(json.dumps(facts,ensure_ascii=False,indent=2),encoding='utf8')
    rows=[];errors=[]
    with sync_playwright() as pw:
        browser=pw.chromium.launch();ctx=browser.new_context(viewport=dict(width=1440,height=1000));page=ctx.new_page();page.on('pageerror',lambda error:errors.append(str(error)))
        page.goto(base);expect(page.locator('#catalog')).to_have_attribute('aria-busy','false',timeout=65000)
        def check(name,fn):
            try:fn();rows.append(dict(name=name,status='PASS'));print('PASS '+name,flush=True)
            except Exception as error:
                rows.append(dict(name=name,status='FAIL',error=str(error)));page.screenshot(path=str(e/'failure.png'),full_page=True);raise
            finally:(e/'browser.json').write_text(json.dumps(dict(cases=rows,pageErrors=errors),ensure_ascii=False,indent=2),encoding='utf8')
        def query(text):
            page.locator('#query').fill(text);page.locator('#searchForm').evaluate('(f)=>f.requestSubmit()');expect(page.locator('#catalog')).to_have_attribute('aria-busy','false',timeout=65000)
        def open_sku(sku):
            query(sku);page.locator('.product-card').first.get_by_role('button',name='Xem chi tiết').click();expect(page.locator('#detailVariant')).to_be_visible()
        def close():page.get_by_role('button',name='Đóng chi tiết',exact=True).click();expect(page.locator('#productModal')).not_to_be_visible()
        def clean_copy():
            expect(page.locator('#environment')).not_to_be_visible()
            text=page.locator('body').inner_text()
            for banned in ['DEMO ĐỒ ÁN','Không chuyển tiền thật','Email lưu tại inbox local','Đang sử dụng gateway thanh toán test']:assert banned not in text
            page.screenshot(path=str(e/'catalog.png'),full_page=True)
        check('Customer-facing demo/test banner and annotations removed',clean_copy)
        def fields():
            open_sku('TZ-ATLAS-16-512');expect(page.locator('.product-facts')).to_contain_text('Máy tính xách tay')
            expect(page.locator('.spec-table')).to_contain_text('Bộ xử lý');expect(page.locator('.spec-table')).to_contain_text('Dung lượng lưu trữ')
            page.screenshot(path=str(e/'detail-atlas.png'),full_page=True);close()
            open_sku('TZ-NOVA-X-256');expect(page.locator('.product-facts')).to_contain_text('IP68');expect(page.locator('.product-facts')).to_contain_text('Vân tay');close()
        check('Persisted subtype attributes and Vietnamese technical labels visible',fields)
        def facts_and_photos():
            sku=next(v['sku'] for v in variants if 'P40 Pro 5G' in v['product']['name']);open_sku(sku)
            expect(page.locator('.spec-table')).to_contain_text('Camera sau');expect(page.locator('.spec-table')).to_contain_text('Mật độ điểm ảnh')
            assert 'TECHAPI_REVISION' not in page.locator('.spec-table').inner_text()
            expect(page.locator('.detail-photo')).to_be_visible();expect(page.locator('.credit').filter(has_text='CC-BY-SA-4.0').first).to_be_visible()
            assert page.locator('.spec-table .verification.verified').count()==0
            page.screenshot(path=str(e/'detail-huawei.png'),full_page=True);close()
        check('Source-backed camera/PPI, licensed photo and unverified status preserved',facts_and_photos)
        def variants_clean():
            open_sku('DEMO-PHOTO-PX8-A');assert 'SIMULATED' not in page.locator('#detailVariant').inner_text()
            assert 'Photo-model demo only' not in page.locator('#productModalBody').inner_text();close()
        check('Photo product description and configuration labels readable',variants_clean)
        def researched_details():
            open_sku('TZ-TA-CMP-60DC179634')
            expect(page.locator('.spec-table')).to_contain_text('1700')
            expect(page.locator('.spec-table')).to_contain_text('asus.com')
            assert page.locator('.spec-table .verification.verified').count()==0
            page.screenshot(path=str(e/'detail-researched-weight.png'),full_page=True);close()
            open_sku('TZ-TA-CMP-E4149BBE7B');expect(page.locator('.detail-photo')).to_be_visible()
            expect(page.locator('.credit').filter(has_text='ChrisRebb').first).to_be_visible();close()
        check('Reviewed manufacturer source, weight and newly licensed model photo',researched_details)
        def corrected_accessories():
            for sku,kind in [('TZ-TA-PER-826C80385A','Tấm lọc riêng tư'),('TZ-TA-PER-B73A73A23A','Tay treo màn hình')]:
                open_sku(sku);expect(page.locator('.product-facts')).to_contain_text(kind)
                text=page.locator('.spec-table').inner_text()
                assert 'Cỡ màn hình hỗ trợ' in text and 'Độ phân giải' not in text and 'Mật độ điểm ảnh' not in text
                page.screenshot(path=str(e/('detail-'+sku+'.png')),full_page=True);close()
            for sort in ('relevance','price_asc'):
                result=get('/api/products?query=Kensington&spec=DISPLAY_RESOLUTION%3D3840x2160&sort='+sort)
                assert not result['items'],'Accessory must not satisfy a native 4K display hard filter'
        check('Corrected accessory types have no invented integral display, including hard filters',corrected_accessories)
        def responsive():
            for width in (768,390,360):
                page.set_viewport_size(dict(width=width,height=844));page.wait_for_timeout(120)
                assert page.evaluate('document.documentElement.scrollWidth<=innerWidth')
            page.screenshot(path=str(e/'mobile.png'),full_page=True)
            assert not errors,errors
        check('Tablet/mobile and no uncaught browser exceptions',responsive)
        browser.close()
    print(json.dumps(dict(skus=len(variants),photos=len(with_images),browserPassed=len(rows)),ensure_ascii=True))

if __name__=='__main__':main()
