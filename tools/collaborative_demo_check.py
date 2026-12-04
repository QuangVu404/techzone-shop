"""Real JWT/browser collaborative acceptance; mutations of consent only on clean reproduction."""
from pathlib import Path
import argparse,json,os,time
ROOT=Path(__file__).resolve().parents[1]
os.environ['PLAYWRIGHT_BROWSERS_PATH']=str(ROOT/'out/playwright-browsers')
from playwright.sync_api import sync_playwright,expect


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--settings',type=Path,default=ROOT/'out/demo/settings.json')
    parser.add_argument('--evidence-dir',type=Path,required=True)
    parser.add_argument('--exercise-consent',action='store_true')
    args=parser.parse_args();e=args.evidence_dir.resolve()
    if not e.is_relative_to(ROOT/'out/reports') or e.exists():raise ValueError('Use a new evidence directory')
    cfg=json.loads(args.settings.read_text('utf8'));installation=Path(cfg['root']).resolve()
    if args.settings.resolve()!=installation/'out/demo/settings.json' or not (installation==ROOT or installation.parent==ROOT/'out' and installation.name.startswith('demo-clean-')):raise ValueError('Unowned installation')
    if args.exercise_consent and installation==ROOT:raise ValueError('Consent mutation only on isolated reproduction')
    e.mkdir(parents=True);base=f"http://localhost:{cfg['http']}";errors=[];tokens={};results={}
    with sync_playwright() as p:
        browser=p.chromium.launch();ctx=browser.new_context(viewport=dict(width=1440,height=1100));page=ctx.new_page()
        page.on('pageerror',lambda err:errors.append(str(err)))
        def response(r):
            if '/protocol/openid-connect/token' in r.url and r.status==200:tokens.update(r.json())
        page.on('response',response)
        def api(path,method='GET',data=None,auth=True):
            r=ctx.request.fetch(base+path,method=method,data=data,headers={'Authorization':'Bearer '+tokens['access_token']} if auth else {})
            assert r.status==200,(path,r.status,r.text());return r.json()
        def query(sku):
            page.locator('#query').fill(sku);page.locator('#searchForm').evaluate('(f)=>f.requestSubmit()')
            expect(page.locator('#catalog')).to_have_attribute('aria-busy','false',timeout=65000)
        try:
            page.goto(base);expect(page.locator('#catalog')).to_have_attribute('aria-busy','false',timeout=65000)
            query('TZ-CMP-563446DE22')
            card=page.locator('.product-card').first;primary=int(card.get_attribute('data-variant-id'))
            public=api(f'/api/products/variants/{primary}/recommendations',auth=False)
            assert public['strategy']=='RANKING' and public['personalized'] is False
            page.locator('#authButton').click();page.locator('#oidcLogin').click()
            page.locator('#username').fill('demo-cf@techzone.invalid');page.locator('#password').fill('DemoTechZone2026!');page.locator('#kc-login').click()
            expect(page.locator('#authButton')).to_have_text('Đã kết nối',timeout=45000)
            expect(page.locator('#personalizationEnabled')).to_be_checked(timeout=15000)
            prefs=api('/api/personalization/preferences');assert prefs['enabled'] and prefs['demoSynthetic']
            query('TZ-CMP-563446DE22');page.locator('.product-card').first.get_by_role('button',name='Xem chi tiết',exact=True).click()
            expect(page.locator('#productModal .recommendation-card')).to_have_count(len(public['items']),timeout=65000)
            expect(page.locator('#productModalBody')).to_contain_text('Dành cho bạn')
            expect(page.locator('#productModalBody')).to_contain_text('Dữ liệu mô phỏng DEMO')
            personalized=api(f'/api/products/variants/{primary}/recommendations?context=personalized')
            assert personalized['strategy']=='HYBRID' and personalized['personalized'] and personalized['personalizationSource']=='DEMO_SYNTHETIC'
            assert personalized['items'][0]['sku']=='TZ-KEY-E3788E1F91'
            assert {i['variantId'] for i in personalized['items']}=={i['variantId'] for i in public['items']}
            assert [i['variantId'] for i in personalized['items']]!=[i['variantId'] for i in public['items']]
            assert all(i['image'] and i['image']['sha256'] for i in personalized['items'])
            page.screenshot(path=str(e/'hybrid-demo.png'),full_page=True)
            rec=page.locator('#productModal .recommendation-card').first
            expect(rec).to_have_attribute('data-recommendation-id',str(personalized['items'][0]['variantId']))
            rec.locator('.recommendation-photo').evaluate('(img)=>img.decode()')
            rec.locator('.recommendation-title').click()
            expect(page.locator('#productModalBody .sku').first).to_have_text(personalized['items'][0]['sku'],timeout=20000)
            page.screenshot(path=str(e/'accessory-detail.png'),full_page=True)
            results=dict(status='PASS',public=public,personalized=personalized,preferences=prefs)
            if args.exercise_consent:
                page.locator('#productModal .btn-close').click()
                page.locator('#authButton').click()
                with page.expect_response(lambda r:r.url.endswith('/api/personalization/preferences') and r.request.method=='PUT') as revoked_response:
                    page.locator('#personalizationEnabled').uncheck()
                assert revoked_response.value.status==200
                expect(page.locator('#personalizationStatus')).to_contain_text('Đã tắt')
                disabled=api(f'/api/products/variants/{primary}/recommendations?context=personalized');assert not disabled['personalized'] and disabled['strategy']=='RANKING'
                with page.expect_response(lambda r:r.url.endswith('/api/personalization/preferences') and r.request.method=='PUT') as enabled_response:
                    page.locator('#personalizationEnabled').check()
                assert enabled_response.value.status==200
                expect(page.locator('#personalizationStatus')).to_contain_text('Đã bật')
                cold=api(f'/api/products/variants/{primary}/recommendations?context=personalized');assert not cold['personalized']
                mouse=api('/api/products?query=TZ-MOU-2C0C01A33E',auth=False)['items'][0]['variantId']
                import uuid
                event=dict(variantId=mouse,eventKey=str(uuid.uuid4()))
                assert api('/api/personalization/views','POST',event)['recorded']
                assert not api('/api/personalization/views','POST',event)['recorded']
                recovered=api(f'/api/products/variants/{primary}/recommendations?context=personalized');assert recovered['strategy']=='HYBRID'
                results['consentChecks']=dict(revoked=disabled['strategy'],cold=cold['strategy'],recovered=recovered['strategy'],deduplicated=True)
                page.screenshot(path=str(e/'consent-recovered.png'),full_page=True)
            assert not errors,errors
        except Exception:
            page.screenshot(path=str(e/'failure.png'),full_page=True)
            (e/'failure.txt').write_text(page.locator('body').inner_text(),encoding='utf8');raise
        finally:
            (e/'results.json').write_text(json.dumps(dict(**results,pageErrors=errors),ensure_ascii=False,indent=2),encoding='utf8');browser.close()
    print('PASS real JWT, HYBRID order, eligible set, images and exact detail navigation',flush=True)

if __name__=='__main__':main()
