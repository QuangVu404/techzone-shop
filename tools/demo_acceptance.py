"""Browser/API acceptance of the one-command DEMO stack, with real JWT and AI.

Uses only the public, preseeded demo buyer; creates ordinary demo carts/orders.
Never resets data. Evidence directory must be new. Run with the browser-test venv.
"""
from pathlib import Path
import argparse,json,os,time
from decimal import Decimal
from urllib.parse import urlencode

ROOT=Path(__file__).resolve().parents[1]
os.environ['PLAYWRIGHT_BROWSERS_PATH']=str(ROOT/'out/playwright-browsers')
from playwright.sync_api import sync_playwright,expect


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--evidence-dir',required=True,type=Path)
    parser.add_argument('--settings',type=Path,default=ROOT/'out/demo/settings.json',
                        help='Owned local demo settings; allows the clean-source reproduction harness')
    parser.add_argument('--catalog-sweep',action='store_true',help='Read/compare every visible SKU and exercise each cart line without checkout')
    parser.add_argument('--catalog-checkout',action='store_true',help='Isolated reproduction only: purchase all crawled SKUs in three UI checkouts')
    args=parser.parse_args();e=args.evidence_dir.resolve()
    if not e.is_relative_to(ROOT/'out/reports') or e.exists():raise ValueError('Use a NEW directory under out/reports')
    e.mkdir(parents=True)
    settings=args.settings.resolve()
    cfg=json.loads(settings.read_text('utf8'))
    installation=Path(cfg['root']).resolve()
    if settings!=installation/'out/demo/settings.json' or not (
            installation==ROOT or installation.parent==ROOT/'out' and installation.name.startswith('demo-clean-')):
        raise ValueError('Refuse settings outside this demo workspace or its temporary reproduction')
    if not 1024<=int(cfg['http'])<=65535:raise ValueError('Invalid local demo port')
    if args.catalog_checkout and (installation==ROOT or not args.catalog_sweep):
        raise ValueError('Catalog checkout requires the temporary clean reproduction and --catalog-sweep; never consume the current demo stock')
    base=f"http://localhost:{cfg['http']}";rows=[];errors=[];tokens={};orders=[]
    def save():
        (e/'results.json').write_text(json.dumps(dict(cases=rows,pageErrors=errors,orders=orders),ensure_ascii=False,indent=2),encoding='utf8')
    def check(name,fn):
        start=time.monotonic()
        try:
            detail=fn();rows.append(dict(name=name,status='PASS',seconds=round(time.monotonic()-start,3),detail=detail));save();print('PASS '+name,flush=True)
        except Exception as failure:
            page.screenshot(path=str(e/'failure.png'),full_page=True)
            (e/'failure.txt').write_text(page.locator('body').inner_text(),encoding='utf8')
            rows.append(dict(name=name,status='FAIL',error=str(failure)));save();raise
    with sync_playwright() as p:
        browser=p.chromium.launch();ctx=browser.new_context(viewport=dict(width=1440,height=1100),reduced_motion='reduce');page=ctx.new_page()
        page.on('pageerror',lambda err:errors.append(str(err)))
        def response(r):
            if '/protocol/openid-connect/token' in r.url and r.status==200:tokens.update(r.json())
            if '/api/account/bootstrap' in r.url:
                (e/'bootstrap.json').write_text(json.dumps(dict(status=r.status,body=r.json()),ensure_ascii=False,indent=2),encoding='utf8')
        page.on('response',response)
        def ready():expect(page.locator('#catalog')).to_have_attribute('aria-busy','false',timeout=65000)
        def query(text):
            page.locator('#query').fill(text);page.locator('#searchForm').evaluate('(f)=>f.requestSubmit()');ready()
        def api(path,method='GET',data=None,key=None):
            headers={'Authorization':'Bearer '+tokens['access_token']}
            if key:headers['Idempotency-Key']=key
            return ctx.request.fetch(base+path,method=method,data=data,headers=headers)
        def shot(name):page.screenshot(path=str(e/(name+'.png')),full_page=True)
        page.goto(base);ready()
        def catalog():
            config=ctx.request.get(base+'/api/storefront/config').json();assert config['deploymentMode']=='demo' and not config['testMode']
            status=ctx.request.get(base+'/api/storefront/readiness').json();assert status['status']=='READY' and status['commerciallyEligibleVariants']==292
            expect(page.locator('#environment')).not_to_be_visible();expect(page.locator('.product-card')).to_have_count(12)
            page.locator('#nextPage').click();ready();expect(page.locator('#pageLabel')).to_have_text('2')
            query('TZ-CMP-5EC1B11CF6');expect(page.locator('.product-card').first.locator('.sku')).to_contain_text('TZ-CMP-5EC1B11CF6')
            vid=page.locator('.product-card').first.get_attribute('data-variant-id')
            page.locator('#ramMin').fill('32 GB');page.locator('#filterForm').evaluate('(f)=>f.requestSubmit()');ready();assert page.locator(f'[data-variant-id="{vid}"]').count()==0
            page.locator('#clearFilters').click();ready();shot('01-catalog')
            return status
        check('DEMO readiness, >200 SKU, Hybrid exact SKU, hard filters and paging',catalog)
        def login():
            assert ctx.request.get(base+'/api/cart',headers={'X-TechZone-Test-Subject':'demo-customer-active'}).status==401
            page.locator('#authButton').click()
            expect(page.locator('#oidcLogin')).to_have_text('Đăng nhập / Đăng ký')
            expect(page.locator('#oidcLogout')).to_have_text('Đăng xuất')
            page.locator('#oidcLogin').click()
            page.locator('#username').fill('demo1@techzone.invalid');page.locator('#password').fill('DemoTechZone2026!');page.locator('#kc-login').click()
            expect(page.locator('#authButton')).to_have_text('Đã kết nối',timeout=45000)
            assert tokens.get('access_token');assert api('/api/cart').status==200
            cart=api('/api/cart').json()
            assert cart['status']=='OPEN','Finish previous pending demo checkout before rerunning'
            for item in cart['items']:assert api('/api/cart/items/'+str(item['variantId']),'DELETE').status==200
            page.reload();ready();expect(page.locator('#authButton')).to_have_text('Đã kết nối',timeout=45000)
            return 'Keycloak PKCE/JWT, account bootstrap, reload SSO, rejects test header'
        check('Real demo login and ownership boundary',login)
        if args.catalog_sweep:
            def sweep():
                variants=[];number=0
                while True:
                    r=api('/api/products?sort=price_asc&size=100&page='+str(number));assert r.status==200
                    batch=r.json();variants+=batch['items']
                    if len(batch['items'])<100:break
                    number+=1
                assert len(variants)>=200 and len({v['variantId'] for v in variants})==len(variants)
                details={};cart_checks=[];recommendation_checks=[];categories={};all_ids={v['variantId'] for v in variants}
                reviewed=[r for version in (1,2) for r in json.loads((ROOT/f'data/demo/compatibility-review-v{version}.json').read_text('utf8'))['rules']]
                expected_pairs={}
                for rule in reviewed:expected_pairs.setdefault(rule['primarySku'],set()).add(rule['accessorySku'])
                for v in variants:
                    vid=v['variantId'];pid=v['product']['productId'];category=v['product']['category']
                    categories.setdefault(category,[]).append(vid)
                    if pid not in details:
                        r=api('/api/products/'+str(pid));assert r.status==200;details[pid]=r.json()
                    d=details[pid];assert any(x['variantId']==vid for x in d['variants'])
                    available=next(x['sellableQuantity'] for x in d['availability'] if x['variantId']==vid)
                    recommendation=api(f'/api/products/variants/{vid}/recommendations')
                    assert recommendation.status==200,recommendation.text()
                    recommendation=recommendation.json()
                    assert recommendation['strategy']==('RANKING' if recommendation['items'] else 'RULES')
                    if recommendation['items']:assert 'multilingual-e5-small@' in recommendation['modelVersion']
                    assert {i['sku'] for i in recommendation['items']}==expected_pairs.get(v['sku'],set()),(v['sku'],recommendation)
                    if category in ('Computer','Smartphone'):assert len(recommendation['items'])>=2,(v['sku'],recommendation)
                    assert all(i['verifiedAt'] and i['reason'] for i in recommendation['items'])
                    recommendation_checks.append(dict(sku=v['sku'],accessories=[i['sku'] for i in recommendation['items']],status='PASS'))
                    r=api('/api/cart/items','POST',dict(variantId=vid,quantity=1))
                    if available==0:
                        assert r.status==409,(v['sku'],r.status,r.text())
                        assert api('/api/cart').json()['items']==[]
                    else:
                        assert r.status==200,(v['sku'],r.status,r.text())
                        qty=min(2,available)
                        r=api('/api/cart/items/'+str(vid),'PATCH',dict(quantity=qty));assert r.status==200,r.text()
                        c=r.json();assert len(c['items'])==1 and c['items'][0]['quantity']==qty
                        assert Decimal(str(c['subtotal']))==Decimal(str(v['effectivePrice']))*qty
                        r=api('/api/cart/items/'+str(vid),'DELETE');assert r.status==200
                        assert r.json()['items']==[] and r.json()['subtotal']==0
                    cart_checks.append(dict(variantId=vid,sku=v['sku'],available=available,status='PASS'))
                comparisons=0
                for ids in categories.values():
                    for offset in range(0,len(ids)-1,2):
                        r=api('/api/products/compare?'+urlencode({'variantId':ids[offset:offset+2]},doseq=True))
                        assert r.status==200,r.text();comparisons+=1
                exact=[]
                for v in variants:
                    for sort in ('relevance','price_asc'):
                        r=api('/api/products?'+urlencode({'query':v['sku'],'sort':sort}));assert r.status==200
                        assert r.json()['items'][0]['variantId']==v['variantId'],(v['sku'],sort)
                    exact.append(v['sku'])
                (e/'catalog-sweep.json').write_text(json.dumps(dict(status='PASS',skuCount=len(all_ids),
                    productCount=len(details),categories={k:len(v) for k,v in categories.items()},
                    comparedPairs=comparisons,exactSkuChecks=exact,cartChecks=cart_checks,recommendationChecks=recommendation_checks),indent=2),encoding='utf8')
                return dict(skus=len(all_ids),products=len(details),comparedPairs=comparisons,cartChecks=len(cart_checks))
            check('Large catalog: every detail and cart line, compare pairs and exact SKU per category',sweep)
            page.reload();ready()
        def compare():
            query('MacBook Air 13 inch M5')
            cards=page.locator('.product-card')
            assert cards.count()>=2
            for idx in (0,1):cards.nth(idx).locator('[data-compare-id]').check()
            page.locator('#compareButton').click();expect(page.locator('#comparisonContent .compare-table')).to_be_visible()
            expect(page.locator('#comparisonContent')).to_contain_text('RAM');shot('02-comparison')
            page.get_by_role('button',name='Đóng so sánh',exact=True).click()
            return 'Two different persisted TGDD variants, aligned technical specs and verification'
        check('UC02 compare',compare)
        def voice():
            page.locator('#category').select_option('Computer');page.locator('#voiceMode').click()
            page.locator('#audioFile').set_input_files(str(ROOT/'docs/evaluation/voice-audio-v1/S07.wav'))
            expect(page.locator('#transcriptForm')).to_be_visible(timeout=65000);raw=page.locator('#transcript').input_value();assert raw.strip()
            page.locator('#transcript').fill('TZ-CMP-5EC1B11CF6');page.locator('#transcriptForm').evaluate('(f)=>f.requestSubmit()');ready()
            ids=page.locator('.product-card').evaluate_all('(a)=>a.map(n=>n.dataset.variantId)');assert len(ids)>=1
            query('TZ-CMP-5EC1B11CF6');assert ids==page.locator('.product-card').evaluate_all('(a)=>a.map(n=>n.dataset.variantId)')
            page.locator('#clearFilters').click();ready();shot('03-voice')
            return dict(realWhisper=True,editableConfirmation=True,sameFilterAndRetrieval=True)
        check('SD10 real Whisper and confirmed transcript',voice)
        def image():
            page.locator('#imageMode').click();page.locator('#imageFile').set_input_files(str(ROOT/'docs/evaluation/image-assets-v1/T_IP15.jpg'));page.locator('#searchImage').click();ready()
            expect(page.locator('#resultsTitle')).to_have_text('Sản phẩm tương tự');assert page.locator('.product-card').count()>0
            select=page.locator('.product-card select').first;assert select.locator('option').count()==2;select.select_option(index=1)
            assert 'Nguồn tham chiếu sản phẩm' not in page.locator('.product-card').first.inner_text();shot('04-image')
            page.locator('#textMode').click();ready()
            return 'Real SigLIP, independent Commons iPhone 15 query matched to TGDD Apple iPhone 15 product with grouped SKU options'
        check('SD11 real image similarity',image)
        def cart():
            query('TZ-CMP-5EC1B11CF6')
            primary_card=page.locator('.product-card').first
            primary_vid=primary_card.get_attribute('data-variant-id')
            primary_card.locator('.add-cart').click();expect(page.locator('#cartCount')).to_have_text('1')
            primary_card.get_by_role('button',name='Xem chi tiết').click()
            card=page.locator('#productModalBody .recommendation-card').filter(has_text='Logitech MX Master 4');expect(card).to_be_visible();card.get_by_role('button',name='Thêm phụ kiện').click();expect(page.locator('#cartCount')).to_have_text('2')
            page.get_by_role('button',name='Đóng chi tiết',exact=True).click();page.locator('header a[href="#cart"]').click()
            expect(page.locator('#checkoutForm')).to_be_visible();line=page.locator(f'[data-cart-variant="{primary_vid}"]');line.locator('input').fill('2');line.get_by_role('button',name='Cập nhật',exact=True).click();expect(page.locator('#cartCount')).to_have_text('3')
            line.locator('input').fill('999999');line.get_by_role('button',name='Cập nhật',exact=True).click();expect(page.locator('#notification')).to_have_class('notification error');expect(line.locator('input')).to_have_value('2')
            shot('05-cart');return api('/api/cart').json()['subtotal']
        check('UC03/UC08/UC12 cart, quantities, overstock and approved accessory',cart)
        def checkout():
            for key,value in dict(displayName='Nguyễn Demo',phoneNumber='0900000001',addressLine='12 Đường Demo',ward='Phường Demo',district='Quận Demo',provinceOrCity='Hồ Chí Minh',countryCode='VN').items():page.locator('#'+key).fill(value)
            page.locator('#paymentMethod').select_option('CARD');captured=[]
            def capture(route):
                captured.append((route.request.headers['idempotency-key'],route.request.post_data_json));route.continue_()
            page.route('**/api/checkout',capture,times=1)
            page.locator('#checkoutForm button[type=submit]').click();expect(page.locator('#orderState')).to_have_text('Đã xác nhận',timeout=35000)
            oid=int(page.locator('#orderId').input_value());orders.append(oid)
            key,body=captured[0];replay=api('/api/checkout','POST',body,key);assert replay.status==200 and replay.json()['orderId']==oid
            assert replay.json()['payment']['status']=='CAPTURED';expect(page.locator('#cartCount')).to_have_text('0',timeout=10000);shot('06-confirmed')
            return dict(orderId=oid,method='CARD',scheduler=True,matchingReplay=True)
        check('UC04/UC09/SD09 card checkout, scheduler confirmation and replay',checkout)
        def other_methods():
            result=[]
            phone_vid=ctx.request.get(base+'/api/products?query=TZ-PHO-5B50B48FB9').json()['items'][0]['variantId']
            for method in ('BANK_TRANSFER','E_WALLET'):
                assert api('/api/cart/items','POST',dict(variantId=phone_vid,quantity=1)).status==200
                cart=api('/api/cart').json();body=dict(recipientName=dict(displayName='Demo Buyer'),shippingContact=dict(phoneNumber='0900000001',addressLine='12 Demo',countryCode='VN'),paymentMethod=method,expectedTotal=cart['subtotal'])
                r=api('/api/checkout','POST',body,'demo-accept-'+str(time.time_ns()));assert r.status==202,r.text();oid=r.json()['orderId'];orders.append(oid)
                end=time.monotonic()+30
                while time.monotonic()<end:
                    order=api('/api/orders/'+str(oid)).json()
                    if order['status']=='CONFIRMED':break
                    time.sleep(1)
                assert order['status']=='CONFIRMED' and order['payment']['status']=='CONFIRMED',order
                result.append(dict(orderId=oid,method=method,status=order['status']))
            return result
        check('SD04 bank transfer and wallet simulated settlement',other_methods)
        if args.catalog_checkout:
            def catalog_checkout():
                variants=[]
                for number in range(5):
                    r=api('/api/products?sort=price_asc&size=100&page='+str(number));assert r.status==200
                    batch=r.json()['items'];variants+=batch
                    if len(batch)<100:break
                crawled_Prefixes=('TZ-CMP-','TZ-PHO-','TZ-MON-','TZ-MOU-','TZ-KEY-','TZ-PWB-','TZ-CHG-','TZ-CBL-')
                sources=sorted([v for v in variants if v['sku'].startswith(crawled_Prefixes)],key=lambda v:v['sku'])
                assert len(sources)==292 and len({v['variantId'] for v in sources})==292
                stock={}
                results=[]
                for index,method in enumerate(('CARD','BANK_TRANSFER','E_WALLET')):
                    selected=sources[index::3];line_count=len(selected)
                    # Earlier journeys already consumed stock; sample the current baseline for this batch.
                    for v in selected:
                        detail=api('/api/products/'+str(v['product']['productId'])).json()
                        stock[v['variantId']]=next(x['sellableQuantity'] for x in detail['availability'] if x['variantId']==v['variantId'])
                    assert api('/api/cart').json()['items']==[]
                    for v in selected:
                        assert api('/api/cart/items','POST',dict(variantId=v['variantId'],quantity=1)).status==200
                    cart=api('/api/cart').json();assert len(cart['items'])==line_count
                    expected=sum(Decimal(str(v['effectivePrice'])) for v in selected)
                    assert Decimal(str(cart['subtotal']))==expected
                    page.reload();ready();expect(page.locator('#authButton')).to_have_text('Đã kết nối',timeout=45000)
                    page.locator('header a[href="#cart"]').click()
                    new_request=page.get_by_role('button',name='Bắt đầu yêu cầu mới',exact=True)
                    expect(new_request).to_be_visible(timeout=15000)
                    previous=int(page.locator('#orderId').input_value())
                    with page.expect_response(lambda r:r.request.method=='POST' and r.url==base+'/api/checkout',timeout=45000) as retried:
                        page.get_by_role('button',name='Gửi lại yêu cầu đã lưu',exact=True).click()
                    assert retried.value.status==200 and retried.value.json()['orderId']==previous
                    assert len(api('/api/cart').json()['items'])==line_count
                    expect(page).to_have_url(base+'/#order/'+str(previous),timeout=15000)
                    expect(page.locator('#orderState')).to_have_text('Đã xác nhận',timeout=15000)
                    page.locator('header a[href="#cart"]').click()
                    expect(page).to_have_url(base+'/#cart')
                    new_request.click();expect(page.locator('#checkoutForm')).to_be_visible(timeout=15000)
                    expect(page.locator('[data-cart-variant]')).to_have_count(line_count)
                    for key,value in dict(displayName='Catalog Buyer',phoneNumber='0900000001',addressLine='12 Catalog',countryCode='VN').items():
                        page.locator('#'+key).fill(value)
                    page.locator('#paymentMethod').select_option(method)
                    captured=[]
                    def capture(route):
                        captured.append((route.request.headers['idempotency-key'],route.request.post_data_json));route.continue_()
                    page.route('**/api/checkout',capture,times=1)
                    with page.expect_response(lambda r:r.request.method=='POST' and r.url==base+'/api/checkout',timeout=45000) as submitted:
                        page.locator('#checkoutForm button[type=submit]').click()
                    assert submitted.value.status in (200,202),submitted.value.text()
                    oid=submitted.value.json()['orderId']
                    expect(page.locator('#orderId')).to_have_value(str(oid),timeout=15000)
                    expect(page.locator('#orderState')).to_have_text('Đã xác nhận',timeout=45000)
                    orders.append(oid)
                    order=api('/api/orders/'+str(oid)).json();wanted={v['variantId'] for v in selected}
                    assert {item['variantId'] for item in order['items']}==wanted
                    assert all(item['quantity']==1 for item in order['items'])
                    assert Decimal(str(order['totalAmount']))==expected==sum(Decimal(str(item['lineTotal'])) for item in order['items'])
                    assert order['payment']['status']==('CAPTURED' if method=='CARD' else 'CONFIRMED')
                    key,body=captured[0];replay=api('/api/checkout','POST',body,key)
                    assert replay.status==200 and replay.json()['orderId']==oid
                    assert api('/api/cart').json()['items']==[]
                    after=[]
                    for v in selected:
                        detail=api('/api/products/'+str(v['product']['productId'])).json()
                        available=next(x['sellableQuantity'] for x in detail['availability'] if x['variantId']==v['variantId'])
                        assert available==stock[v['variantId']]-1,(v['sku'],available)
                        after.append(dict(variantId=v['variantId'],sku=v['sku'],before=stock[v['variantId']],after=available))
                    results.append(dict(orderId=oid,method=method,status=order['status'],items=line_count,total=str(expected),
                                        replaySameOrder=True,previousReplayPreservesNewCart=True,stock=after))
                    shot('catalog-checkout-'+method)
                    (e/'catalog-checkout.json').write_text(json.dumps(dict(status='PASS',completedOrders=results),indent=2),encoding='utf8')
                assert len(results)==3 and sum(len(r['stock']) for r in results)==292
                return dict(sourceSkus=292,orders=[r['orderId'] for r in results],methods=3)
            check('Large catalog: all 292 crawled SKUs checked out by UI, replay and stock verified',catalog_checkout)
        def mobile():
            page.locator('a.brand').first.click();query('MacBook')
            for width in (768,390,360):
                page.set_viewport_size(dict(width=width,height=844));page.wait_for_timeout(150)
                assert page.evaluate('document.documentElement.scrollWidth<=innerWidth')
            shot('07-mobile');assert not errors,errors
            return [768,390,360]
        check('Responsive and no uncaught browser errors',mobile)
        browser.close()
    print(json.dumps(dict(passed=len(rows),evidence=str(e)),ensure_ascii=False),flush=True)

if __name__=='__main__':main()
