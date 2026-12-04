"""Assertions for the actual cart queue, same-owner response delay, and UI validation."""
import os,sys,json
from runtime import ROOT,OUT
from api_probes import customer,call
os.environ['PLAYWRIGHT_BROWSERS_PATH']=str(ROOT/'out/playwright-browsers')
from playwright.sync_api import sync_playwright,expect

def main():
    subject,_=customer();assert call('/api/cart',subject=subject)[0]==200
    assert call('/api/cart/items','POST',dict(variantId=3001,quantity=1),subject)[0]==200
    cases=[];errors=[]
    with sync_playwright() as p:
        browser=p.chromium.launch();page=browser.new_page(viewport=dict(width=1280,height=950),reduced_motion='reduce');page.on('pageerror',lambda e:errors.append(str(e)))
        page.goto('http://localhost:18080');expect(page.locator('#catalog')).to_have_attribute('aria-busy','false',timeout=60000)
        page.locator('#authButton').click();page.locator('#credential').fill(subject);page.locator('#authForm').evaluate('(f)=>f.requestSubmit()');expect(page.locator('#authModal')).not_to_be_visible()
        page.locator('header a[href="#cart"]').click();expect(page.locator('[data-cart-variant="3001"] input')).to_have_value('1')
        held={};patches=[]
        def hold_patch(route):
            response=route.fetch();patches.append(route.request.post_data_json)
            if len(patches)==1:held.update(route=route,response=response)
            else:route.fulfill(response=response)
        page.route('**/api/cart/items/3001',hold_patch)
        line=page.locator('[data-cart-variant="3001"]');line.locator('input').fill('2');line.get_by_role('button',name='Cập nhật',exact=True).click()
        for _ in range(100):
            if held:break
            page.wait_for_timeout(30)
        assert held
        line.locator('input').fill('3');line.get_by_role('button',name='Cập nhật',exact=True).click();page.locator('#cartContent').get_by_role('button',name='Tải lại',exact=True).click()
        page.wait_for_timeout(300);assert len(patches)==1,'Second mutation must wait for first response'
        held['route'].fulfill(response=held['response']);expect(page.locator('#cartCount')).to_have_text('3');expect(page.locator('[data-cart-variant="3001"] input')).to_have_value('3')
        page.wait_for_timeout(300);backend=call('/api/cart',subject=subject)[1];assert backend['items'][0]['quantity']==3 and backend['subtotal']==71970000
        cases.append(dict(name='Delayed PATCH2 cannot overwrite PATCH3; queued load shares ordering',status='PASS',quantity=3,subtotal=backend['subtotal'],requestOrder=patches))
        page.unroute('**/api/cart/items/3001')
        held={};mutations=[]
        def hold_read(route):
            response=route.fetch()
            if not held:held.update(route=route,response=response)
            else:route.fulfill(response=response)
        page.route('**/api/cart',hold_read)
        page.on('request',lambda r:mutations.append(r.method) if r.method in ['POST','DELETE'] and '/api/cart/items' in r.url else None)
        page.locator('#cartContent').get_by_role('button',name='Tải lại',exact=True).click()
        for _ in range(100):
            if held:break
            page.wait_for_timeout(30)
        assert held
        page.locator('[data-cart-variant="3001"]').get_by_role('button',name='Xóa',exact=True).click()
        page.locator('header a.brand[href="#catalog"]').click();page.locator('#query').fill('TZ-ATLAS-16-512');page.locator('#searchForm').evaluate('(f)=>f.requestSubmit()')
        expect(page.locator('#catalog')).to_have_attribute('aria-busy','false',timeout=60000);page.locator('[data-variant-id="3001"] .add-cart').click()
        page.wait_for_timeout(300);assert not mutations,'Remove/add must not race delayed cart read'
        held['route'].fulfill(response=held['response']);expect(page.locator('#cartCount')).to_have_text('1',timeout=10000)
        page.unroute('**/api/cart');page.locator('header a[href="#cart"]').click();expect(page.locator('[data-cart-variant="3001"] input')).to_have_value('1')
        backend=call('/api/cart',subject=subject)[1];assert backend['items'][0]['quantity']==1 and backend['subtotal']==23990000 and mutations==['DELETE','POST']
        cases.append(dict(name='Delayed load then remove/add stay serialized',status='PASS',quantity=1,subtotal=backend['subtotal'],requestOrder=mutations))
        requests=[];page.on('request',lambda r:requests.append(r.url) if '/api/checkout' in r.url else None)
        for field,value in [('displayName','\u00a0'),('displayName','\u0085\ufeff'),('phoneNumber','\u202f'),('addressLine','\u2007'),('countryCode','12')]:
            for key,val in dict(displayName='Buyer',phoneNumber='0900000001',addressLine='Address',countryCode='VN').items():page.locator('#'+key).fill(val)
            page.locator('#'+field).fill(value);assert not page.locator('#checkoutForm').evaluate('(f)=>f.checkValidity()'),(field,value)
            page.locator('#checkoutForm button[type=submit]').click();page.wait_for_timeout(60)
        assert not requests;cases.append(dict(name='UI Unicode required text/country validation prevents invalid checkout',status='PASS',checkoutRequests=0))
        assert not errors,errors
        destination=ROOT/'out/reports/frontend';destination.mkdir(parents=True,exist_ok=True)
        page.screenshot(path=str(destination/'cart-regression.png'),full_page=True)
        (destination/'fpa-browser-results.json').write_text(json.dumps(dict(cases=cases,pageErrors=errors),ensure_ascii=False,indent=2),encoding='utf8');browser.close()
    print('3 additional browser regression groups PASS')
if __name__=='__main__':main()
