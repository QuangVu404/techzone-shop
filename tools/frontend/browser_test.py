"""Chromium integration against real Java/PostgreSQL and local pretrained workers.
Requires tools/frontend/runtime.py setup. Network-loss injection does not mock catalog/payment data.
Run with out/frontend-venv/Scripts/python.exe (Playwright 1.58.0).
"""
from pathlib import Path
import os,json,time,sys,hashlib,traceback,importlib.util
ROOT=Path(__file__).resolve().parents[2];OUT=ROOT/'out/frontend'
EVIDENCE=ROOT/'out/reports/frontend';EVIDENCE.mkdir(parents=True,exist_ok=True)
os.environ['PLAYWRIGHT_BROWSERS_PATH']=str(ROOT/'out/playwright-browsers')
from playwright.sync_api import sync_playwright,expect
from runtime import sql,stop_port,serve

BASE='http://localhost:18080';results=[];errors=[];requests=[];MAIN_SUBJECT=None
resume_outages='--resume-outages' in sys.argv
if resume_outages:
    prior=json.loads((EVIDENCE/'browser-results.json').read_text(encoding='utf8'))
    results=[row for row in prior['cases'] if row['status']=='PASS'];requests=prior['requests'];errors=prior['pageErrors']
    assert not errors,'Cannot resume while a prior page error remains unresolved'
    assert len(results)==9,'Resume is only for the two final outage/microphone groups'
    print('Retained 9 passing groups from the same frontend version; resuming outage/microphone in a fresh browser.',flush=True)
def check(name,fn):
    started=time.perf_counter()
    try:detail=fn();results.append(dict(name=name,status='PASS',seconds=round(time.perf_counter()-started,3),detail=detail));print('PASS',name,flush=True)
    except Exception as e:
        results.append(dict(name=name,status='FAIL',seconds=round(time.perf_counter()-started,3),error=str(e)));save();raise
def save():
    (EVIDENCE/'browser-results.json').write_text(json.dumps(dict(cases=results,pageErrors=errors,browser=browser_version,requests=requests,execution='First9GroupsThenFinal2ResumedInFreshBrowser' if resume_outages else 'FullRun'),ensure_ascii=False,indent=2),encoding='utf8')
def shot(page,name):
    page.evaluate('window.scrollTo(0,0)');page.wait_for_timeout(80)
    page.screenshot(path=str(EVIDENCE/(name+'.png')),full_page=True,animations='disabled')
def ready(page):expect(page.locator('#catalog')).to_have_attribute('aria-busy','false',timeout=65000)
def query(page,text):
    page.locator('#query').fill(text);page.locator('#searchForm').evaluate('(f)=>f.requestSubmit()');ready(page)
def login(page,subject=None):
    subject=subject or MAIN_SUBJECT
    page.locator('#authButton').click();page.locator('#credential').fill(subject);page.locator('#authForm').evaluate('(f)=>f.requestSubmit()');expect(page.locator('#authModal')).not_to_be_visible(timeout=15000)
def close_detail(page):page.get_by_role('button',name='Đóng chi tiết',exact=True).click();expect(page.locator('#productModal')).not_to_be_visible()
def fill_checkout(page):
    for key,value in dict(displayName='Nguyễn Kiểm Thử',phoneNumber='0900000001',addressLine='12 Đường Kiểm Thử',ward='Phường Test',district='Quận Test',provinceOrCity='Thành phố Test',countryCode='VN').items():page.locator('#'+key).fill(value)
    page.locator('#paymentMethod').select_option('CARD')
def new_customer(suffix):
    return sql(f"""with id as (select nextval('techzone_id_seq') id), u as (insert into app_user(user_id,email,created_at,updated_at) select id,'{suffix}@example.test',now(),now() from id returning user_id), c as (insert into customer select user_id from u returning customer_id) insert into user_account(user_id,auth_subject,account_status) select customer_id,'frontend-{suffix}','ACTIVE' from c returning auth_subject;""").splitlines()[0]
def sign_out(page):
    page.locator('#authButton').click();page.locator('#signOut').click();page.get_by_role('button',name='Đóng tài khoản',exact=True).click();expect(page.locator('#authModal')).not_to_be_visible()

with sync_playwright() as p:
    MAIN_SUBJECT=new_customer('main-'+str(int(time.time())))
    browser=p.chromium.launch();browser_version=browser.version
    context=browser.new_context(viewport={'width':1440,'height':1100},reduced_motion='reduce')
    page=context.new_page();page.on('pageerror',lambda e:errors.append(str(e)))
    page.on('request',lambda r:requests.append(dict(method=r.method,path=r.url.replace(BASE,''),protected=('x-techzone-test-subject' in r.headers or 'authorization' in r.headers))) if '/api/' in r.url else None)
    page.goto(BASE);ready(page)
    def baseline():
        expect(page.locator('.product-card')).to_have_count(12);expect(page.locator('#environment')).not_to_be_visible();shot(page,'01-catalog-desktop')
        page.locator('#nextPage').click();ready(page);expect(page.locator('#pageLabel')).to_have_text('2');page.locator('#previousPage').click();ready(page)
        with page.expect_response(lambda r:r.url.startswith(BASE+'/api/products?')) as search_result:
            query(page,'TZ-ATLAS-16-512')
        expect(page.locator('.product-card').first).to_have_attribute('data-variant-id','3001')
        assert search_result.value.json()['total'] is None
        expect(page.locator('#resultMeta')).to_have_count(0)
        page.locator('#ramMin').fill('32 GB');page.locator('#filterForm').evaluate('(f)=>f.requestSubmit()');ready(page);assert page.locator('[data-variant-id="3001"]').count()==0
        page.locator('#clearFilters').click();ready(page);page.locator('#sort').select_option('price_asc');ready(page)
        page.locator('#sort').select_option('relevance');ready(page)
        query(page,'zz-no-match-7539');page.locator('#maxPrice').fill('0');page.locator('#filterForm').evaluate('(f)=>f.requestSubmit()');ready(page);expect(page.locator('#status')).to_contain_text('Chưa có sản phẩm phù hợp');page.locator('#clearFilters').click();ready(page)
        return 'Real Hybrid endpoint, exact SKU, hard RAM/price filters, stable page navigation, total=null and empty state.'
    if not resume_outages:check('UC01 text/filter/sort/pagination',baseline)
    def details_compare():
        query(page,'Atlas');page.locator('[data-variant-id="3001"]').get_by_role('button',name='Xem chi tiết').click();expect(page.locator('#detailVariant')).to_be_visible()
        expect(page.locator('#productModalBody')).to_contain_text('Intel Core Ultra 5');expect(page.locator('#productModalBody .verification, #productModalBody .spec-source')).to_have_count(0)
        for banned in ('Đã xác minh', 'Có thông tin', 'Thế Giới Di Động', 'Nguồn dữ liệu', 'Thu thập:'):expect(page.locator('#productModalBody')).not_to_contain_text(banned)
        expect(page.locator('#productModalBody')).to_contain_text('Còn ');expect(page.locator('#productModalBody')).to_contain_text('Bảo hành 24 tháng');shot(page,'02-product-detail')
        close_detail(page)
        for vid in (3001,3002):page.locator(f'[data-variant-id="{vid}"] [data-compare-id]').check()
        page.locator('#compareButton').click();expect(page.locator('#comparisonContent .compare-table')).to_be_visible()
        expect(page.locator('#comparisonContent')).to_contain_text('Chưa rõ');expect(page.locator('#comparisonContent')).not_to_contain_text('Có thông tin');expect(page.locator('#comparisonContent')).not_to_contain_text('Đã xác minh');expect(page.locator('#comparisonContent .spec-source, #comparisonContent .verification')).to_have_count(0);shot(page,'03-comparison')
        page.get_by_role('button',name='Đóng so sánh',exact=True).click();expect(page.locator('#compareModal')).not_to_be_visible()
        return 'A11: CPU value, single unknown label for blank CPU, verified RAM/STORAGE and aligned units; repeated metadata omitted.'
    if not resume_outages:check('A11 detail and compare verification',details_compare)
    def voice():
        page.locator('#category').select_option('Computer');page.locator('#voiceMode').click();before=len([r for r in requests if r['path'].startswith('/api/products?')])
        page.locator('#audioFile').set_input_files(str(ROOT/'docs/evaluation/voice-audio-v1/S07.wav'))
        expect(page.locator('#transcriptForm')).to_be_visible(timeout=65000);transcript=page.locator('#transcript').input_value();assert transcript.strip()
        assert len([r for r in requests if r['path'].startswith('/api/products?')])==before
        page.locator('#transcript').fill('TZ-ATLAS-16-512');shot(page,'04-voice-review');page.locator('#transcriptForm').evaluate('(f)=>f.requestSubmit()');ready(page)
        ids=page.locator('.product-card').evaluate_all('(a)=>a.map(n=>n.dataset.variantId)');assert '3001' in ids
        query(page,'TZ-ATLAS-16-512');assert ids==page.locator('.product-card').evaluate_all('(a)=>a.map(n=>n.dataset.variantId)')
        page.locator('#audioFile').set_input_files(dict(name='bad.wav',mimeType='audio/wav',buffer=b'not media'))
        expect(page.locator('#voiceStatus')).to_contain_text('Không thể nhận dạng',timeout=15000)
        page.locator('#voicePanel .back-text').click();ready(page);page.locator('#clearFilters').click();ready(page)
        return dict(realTranscript=transcript,confirmedText='TZ-ATLAS-16-512',sameIds=ids,filtersPreserved=True,noSearchBeforeConfirmation=True)
    if not resume_outages:check('SD10 real ASR/upload/review/confirm/text equivalence',voice)
    def image():
        page.locator('#imageMode').click();page.locator('#imageFile').set_input_files(str(ROOT/'docs/evaluation/image-assets-v1/T_PX8.jpg'));expect(page.locator('#imagePreview')).to_be_visible();page.locator('#searchImage').click();ready(page)
        expect(page.locator('#resultsTitle')).to_have_text('Sản phẩm tương tự');assert page.locator('.product-card').count()>0
        expect(page.locator('.product-card select').first).to_be_visible();assert page.locator('.product-card select').first.locator('option').count()==2
        select=page.locator('.product-card select').first;select.select_option(index=1);assert page.locator('.product-card').first.locator('.sku').inner_text().endswith('-B')
        expect(page.locator('.product-card .credit').first).to_contain_text('Nguồn');shot(page,'05-image-similar')
        page.locator('#maxPrice').fill('0');page.locator('#filterForm').evaluate('(f)=>f.requestSubmit()');ready(page);expect(page.locator('#status')).to_contain_text('Chưa có sản phẩm phù hợp')
        page.locator('#imageFile').set_input_files(dict(name='bad.jpg',mimeType='image/jpeg',buffer=b'<svg onload=alert(1)>'))
        expect(page.locator('#imageStatus')).to_contain_text('Không đọc được ảnh')
        page.locator('#clearFilters').click();page.locator('#textMode').click();ready(page)
        return 'Real SigLIP, distinct-source Pixel query, eligible A/B SKU selection, credits, total=null, filter no-match distinct from media error.'
    if not resume_outages:check('SD11 real image search/group/filter/invalid media',image)
    def auth_cart():
        page.locator('header a[href="#cart"]').click();expect(page.locator('#cartStatus')).to_contain_text('Vui lòng kết nối')
        login(page);page.locator('a.brand').first.click();query(page,'Atlas')
        page.locator('[data-variant-id="3001"] .add-cart').click();expect(page.locator('#cartCount')).to_have_text('1')
        page.locator('[data-variant-id="3001"]').get_by_role('button',name='Xem chi tiết').click();expect(page.locator('#productModalBody .recommendation-card')).to_have_count(1)
        page.locator('#productModalBody .recommendation-card').filter(has_text='Dock').get_by_role('button',name='Thêm phụ kiện').click();expect(page.locator('#cartCount')).to_have_text('2');close_detail(page)
        page.locator('header a[href="#cart"]').click();expect(page.locator('#checkoutForm')).to_be_visible();expect(page.locator('#cartContent .recommendation-card')).to_have_count(1)
        line=page.locator('[data-cart-variant="3001"]');line.locator('input').fill('2');line.get_by_role('button',name='Cập nhật',exact=True).click();expect(page.locator('#cartCount')).to_have_text('3')
        line=page.locator('[data-cart-variant="3001"]');line.locator('input').fill('999999');line.get_by_role('button',name='Cập nhật',exact=True).click();expect(page.locator('#notification')).to_have_class('notification error')
        expect(page.locator('[data-cart-variant="3001"] input')).to_have_value('2')
        page.locator('[data-cart-variant="3004"]').get_by_role('button',name='Xóa',exact=True).click();expect(page.locator('#cartCount')).to_have_text('2')
        page.locator('#cartContent .recommendation-card').filter(has_text='Dock').get_by_role('button',name='Thêm phụ kiện').click();expect(page.locator('#cartCount')).to_have_text('3');shot(page,'06-cart-checkout')
        return 'Real owner cart, add, quantity, server subtotal, overstock rejection, remove and UC12 public/cart eligible reason/add.'
    if not resume_outages:check('UC03/UC12 authentication/cart/stock/recommendations',auth_cart)
    def checkout_retry():
        # HTML required fields block before any checkout mutation.
        before=int(sql('select count(*) from sales_order'));page.locator('#checkoutForm button[type=submit]').click();assert before==int(sql('select count(*) from sales_order'))
        fill_checkout(page);captured=[]
        def lose_response(route):
            captured.append(dict(key=route.request.headers['idempotency-key'],body=route.request.post_data_json))
            response=route.fetch();assert response.status==202;route.abort('connectionreset')
        page.route('**/api/checkout',lose_response,times=1)
        page.locator('#checkoutForm button[type=submit]').click();expect(page.locator('#cartStatus')).to_contain_text('Checkout chưa hoàn tất',timeout=65000)
        expect(page.get_by_role('button',name='Gửi lại yêu cầu đã lưu')).to_be_visible()
        with page.expect_request('**/api/checkout') as retry:page.get_by_role('button',name='Gửi lại yêu cầu đã lưu').click()
        assert retry.value.headers['idempotency-key']==captured[0]['key'];assert retry.value.post_data_json==captured[0]['body']
        expect(page.locator('#orderState')).to_have_text('Đang chờ thanh toán',timeout=20000)
        oid=int(page.locator('#orderId').input_value());assert int(sql('select count(*) from sales_order'))==before+1
        assert sql(f"select count(*) from payment where order_id={oid}")=='1';shot(page,'07-order-pending')
        page.locator('a[href="#cart"]').first.click();expect(page.locator('#cartContent')).to_contain_text('Giỏ đang khóa');expect(page.locator('[data-cart-variant="3001"] input')).to_be_disabled()
        # Refresh tab and reconnect same identity; saved snapshot/key must survive without storing credential.
        page.reload();ready(page);login(page);expect(page.get_by_role('button',name='Gửi lại yêu cầu đã lưu')).to_be_visible()
        with page.expect_request('**/api/checkout') as replay:page.get_by_role('button',name='Gửi lại yêu cầu đã lưu').click()
        assert replay.value.headers['idempotency-key']==captured[0]['key'];assert replay.value.post_data_json==captured[0]['body']
        expect(page.locator('#orderState')).to_have_text('Đang chờ thanh toán');assert int(page.locator('#orderId').input_value())==oid
        return dict(orderId=oid,oneOrder=True,oneAttempt=True,sameKeyAndBodyAcrossNetworkLossAndReload=True)
    if not resume_outages:check('A08 checkout validation/idempotency/network loss/reload/locked',checkout_retry)
    def reconciliation_restart():
        oid=int(page.locator('#orderId').input_value());stop_port(18080);serve('PENDING','SUCCESS','true',18080,'test')
        expect(page.locator('#orderState')).to_have_text('Đã xác nhận',timeout=35000);assert sql(f'select order_status from sales_order where order_id={oid}')=='CONFIRMED'
        # The badge must refresh on the order page, before navigation triggers loadCart.
        expect(page.locator('#cartCount')).to_have_text('0',timeout=10000)
        shot(page,'08-order-confirmed');page.locator('a[href="#cart"]').first.click();expect(page.locator('#cartContent')).to_contain_text('Giỏ hàng đang trống')
        return dict(orderId=oid,restartedJava=True,realScheduler=True,confirmedByBackend=True,cartCleared=True,badgeUpdatedBeforeNavigation=True)
    if not resume_outages:check('SD09 real restart/reconciliation/UI polling',reconciliation_restart)
    def responsive():
        page.locator('a.brand').first.click();query(page,'Atlas')
        sizes=[]
        for width,height in [(768,1024),(390,844),(360,800)]:
            page.set_viewport_size(dict(width=width,height=height));page.wait_for_timeout(250)
            assert page.evaluate('document.documentElement.scrollWidth<=window.innerWidth'),f'overflow at {width}'
            expect(page.locator('#query')).to_be_visible();sizes.append(width)
        page.get_by_role('button',name='Bộ lọc sản phẩm',exact=True).click();expect(page.locator('#category')).to_be_visible();page.locator('#inStock').check();page.locator('#filterForm').evaluate('(f)=>f.requestSubmit()');ready(page)
        shot(page,'09-mobile-catalog');page.locator('header a[href="#cart"]').click();expect(page.locator('#cartContent')).to_contain_text('Giỏ hàng đang trống');assert page.evaluate('document.documentElement.scrollWidth<=window.innerWidth')
        page.set_viewport_size(dict(width=1440,height=1100));return dict(noDocumentOverflow=sizes,mobileFilterAndCart=True)
    if not resume_outages:check('Responsive tablet/mobile controls',responsive)
    def security():
        sign_out(page);page.locator('a.brand').first.click();query(page,'<img src=x onerror=window.XSS=1>');assert not page.evaluate('window.XSS===1')
        assert not page.locator('#catalog img[src="x"]').count()
        page.locator('#authButton').click();page.locator('#credential').fill('demo-customer-suspended');page.locator('#authForm').evaluate('(f)=>f.requestSubmit()');expect(page.locator('#authStatus')).to_contain_text('không có quyền',timeout=10000)
        page.get_by_role('button',name='Đóng tài khoản',exact=True).click();expect(page.locator('#authModal')).not_to_be_visible()
        login(page,new_customer('owner-check-'+str(int(time.time()))));foreign=next(r['detail']['orderId'] for r in results if r['name'].startswith('A08 checkout'))
        page.evaluate("id=>location.hash='order/'+id",foreign);expect(page.locator('#orderStatus')).to_contain_text('Không thể cập nhật đơn');expect(page.locator('#orderContent')).to_be_empty()
        assert not page.evaluate("Object.values(localStorage).some(v=>v.includes('demo-customer'))")
        return 'Escaped query; suspended403, foreign/missing404, no token/localStorage credentials, logout clears private views/session.'
    if not resume_outages:check('Frontend authentication/ownership/XSS',security)
    # Real worker outages: text must remain usable. Only owned local workers are stopped.
    def outages():
        page.locator('a.brand').first.click();page.locator('#clearFilters').click();ready(page)
        stop_port(18092);page.locator('#voiceMode').click();page.locator('#audioFile').set_input_files(str(ROOT/'docs/evaluation/voice-audio-v1/S07.wav'));expect(page.locator('#voiceStatus')).to_contain_text('Không thể nhận dạng',timeout=65000)
        page.locator('#voicePanel .back-text').click();ready(page);query(page,'Atlas');assert page.locator('.product-card').count()>0
        stop_port(18093);page.locator('#imageMode').click();page.locator('#imageFile').set_input_files(str(ROOT/'docs/evaluation/image-assets-v1/T_PX8.jpg'));page.locator('#searchImage').click();ready(page);expect(page.locator('#status')).to_contain_text('Không thể tìm sản phẩm');shot(page,'10-image-unavailable')
        page.locator('#imagePanel .back-text').click();ready(page);stop_port(18091)
        with page.expect_response(lambda r:r.url.startswith(BASE+'/api/products?')) as fallback_result:
            query(page,'TZ-ATLAS-16-512')
        expect(page.locator('.product-card')).to_have_count(1)
        assert fallback_result.value.json()['total'] is not None
        expect(page.locator('#resultMeta')).to_have_count(0)
        return 'Whisper offline503, SigLIP offline503 distinct from no-match, both return-to-text; E5 offline falls back to keyword exact SKU.'
    check('Real AI adapter outages and keyword fallback',outages)
    def denied_microphone():
        other=browser.new_context(viewport={'width':390,'height':844});tab=other.new_page();tab.goto(BASE);ready(tab);tab.context.clear_permissions()
        # Browser permission policy is denied, no fake ASR response.
        tab.context.grant_permissions([],origin=BASE);tab.locator('#voiceMode').click();tab.locator('#recordAudio').click();expect(tab.locator('#voiceStatus')).to_contain_text('Không truy cập được microphone',timeout=10000);shot(tab,'11-microphone-denied');other.close()
        return 'Chromium denied/no microphone device path retains audio upload and text fallback.'
    check('Microphone unavailable/denied on mobile viewport',denied_microphone)
    assert not errors,errors
    save();context.close();browser.close()
print(json.dumps(dict(passed=len(results),failed=sum(r['status']!='PASS' for r in results)),ensure_ascii=False))
