"""Additional real-browser security/media/checkout failure scenarios, owned test harness only."""
from pathlib import Path
import os,json,time,base64
ROOT=Path(__file__).resolve().parents[2];E=ROOT/'out/reports/frontend'
os.environ['PLAYWRIGHT_BROWSERS_PATH']=str(ROOT/'out/playwright-browsers')
from playwright.sync_api import sync_playwright,expect
from runtime import sql,OUT
results=[]
def customer(label):
    subject='frontend-edge-'+label+'-'+str(int(time.time()))
    sql(f"with u as (insert into app_user(user_id,email,created_at,updated_at) values(nextval('techzone_id_seq'),'edge@example.test',now(),now()) returning user_id), c as (insert into customer select user_id from u returning customer_id) insert into user_account select customer_id,'{subject}','ACTIVE' from c;")
    return subject
def ready(page):expect(page.locator('#catalog')).to_have_attribute('aria-busy','false',timeout=65000)
def login(page,subject):
    page.locator('#authButton').click();page.locator('#credential').fill(subject);page.locator('#authForm').evaluate('(f)=>f.requestSubmit()');expect(page.locator('#authModal')).not_to_be_visible(timeout=15000)
def cart(page,subject):
    login(page,subject);page.locator('#query').fill('TZ-NOVA-X-256');page.locator('#searchForm').evaluate('(f)=>f.requestSubmit()');ready(page)
    page.locator('[data-variant-id="3003"] .add-cart').click();expect(page.locator('#cartCount')).to_have_text('1');page.locator('header a[href="#cart"]').click();expect(page.locator('#checkoutForm')).to_be_visible()
    for key,value in dict(displayName='Khách Test',phoneNumber='0900000001',addressLine='12 Test',countryCode='VN').items():page.locator('#'+key).fill(value)
def shot(page,name):
    page.evaluate('window.scrollTo(0,0)');page.screenshot(path=str(E/(name+'.png')),full_page=True,animations='disabled')
def check(name,fn):
    start=time.perf_counter()
    try:detail=fn();results.append(dict(name=name,status='PASS',seconds=round(time.perf_counter()-start,3),detail=detail));print('PASS',name,flush=True)
    except Exception as ex:results.append(dict(name=name,status='FAIL',error=str(ex)));raise
    finally:(E/'browser-edge-results.json').write_text(json.dumps(results,ensure_ascii=False,indent=2),encoding='utf8')
with sync_playwright() as p:
    browser=p.chromium.launch();context=browser.new_context(viewport=dict(width=1280,height=900),reduced_motion='reduce')
    def gateway(port,label,expected):
        page=context.new_page();page.goto(f'http://localhost:{port}');ready(page);cart(page,customer(label))
        page.locator('#checkoutForm button[type=submit]').click();expect(page.locator('#orderState')).to_have_text(expected,timeout=15000)
        oid=int(page.locator('#orderId').input_value());assert sql(f'select order_status from sales_order where order_id={oid}')==('CANCELLED' if label=='declined' else 'PENDING_REVIEW')
        expect(page.locator('#cartCount')).to_have_text('1')
        shot(page,'12-order-'+label);page.locator('a[href="#cart"]').first.click()
        expect(page.locator('#cartContent')).to_contain_text('Giỏ đang khóa' if label=='review' else 'Sản phẩm đã chọn')
        page.close();return dict(orderId=oid,status=expected)
    check('Gateway declined renders CANCELLED and reopened cart',lambda:gateway(18082,'declined','Đã hủy'))
    check('Gateway unknown renders PENDING_REVIEW and locked cart',lambda:gateway(18083,'review','Đang đối soát'))
    def price_validation():
        page=context.new_page();page.goto('http://localhost:18080');ready(page);cart(page,customer('conflict'))
        before=sql('select count(*) from sales_order');price=sql('select price from product_variant where variant_id=3003')
        try:
            sql('update product_variant set price=price+1000,sale_price=sale_price+1000 where variant_id=3003')
            page.locator('#checkoutForm button[type=submit]').click();expect(page.locator('#cartStatus')).to_contain_text('Checkout chưa hoàn tất',timeout=15000)
            assert sql('select count(*) from sales_order')==before
            shot(page,'14-checkout-conflict')
        finally:sql(f'update product_variant set price={price},sale_price=15990000 where variant_id=3003')
        # Deliberate bypass of client validation verifies actual server400 displayed, zero mutation.
        page.get_by_role('button',name='Bắt đầu yêu cầu mới').click();expect(page.locator('#checkoutForm')).to_be_visible()
        for key,value in dict(displayName='Khách Test',phoneNumber='0900000001',addressLine='12 Test',countryCode='VN').items():page.locator('#'+key).fill(value)
        def invalid(route):
            body=route.request.post_data_json;body['shippingContact']['countryCode']='';response=route.fetch(post_data=json.dumps(body));assert response.status==400;route.fulfill(response=response)
        page.route('**/api/checkout',invalid,times=1);page.locator('#checkoutForm button[type=submit]').click();expect(page.locator('#cartStatus')).to_contain_text('Dữ liệu chưa hợp lệ',timeout=15000);assert sql('select count(*) from sales_order')==before
        page.close();return 'Real price conflict409 and nested validation400, UI error/recovery, no orders created.'
    check('Checkout409 price change and400 nested validation',price_validation)
    def production():
        page=context.new_page();observed=[];page.on('request',lambda r:observed.append(r.headers));page.goto('http://localhost:18081');ready(page)
        cfg=page.request.get('http://localhost:18081/api/storefront/config').json();assert all(cfg[k]==v for k,v in dict(authenticationMode='deny',testMode=False,testSubjectHeader=None).items())
        page.locator('#authButton').click();expect(page.locator('#authForm')).not_to_be_visible();expect(page.locator('#authDescription')).to_contain_text('Chưa cấu hình identity provider')
        response=page.request.get('http://localhost:18081/api/cart',headers={'X-TechZone-Test-Subject':'demo-customer-active'});assert response.status==401
        assert all('x-techzone-test-subject' not in h for h in observed)
        page.close();return 'Production deny exposes no testHeader/credential form, spoofed test header401, frontend sends no test header.'
    check('Production security test-subject header cannot authenticate',production)
    def drag():
        page=context.new_page();page.goto('http://localhost:18080');ready(page);page.locator('#imageMode').click()
        encoded=base64.b64encode((ROOT/'docs/evaluation/image-assets-v1/T_PX8.jpg').read_bytes()).decode()
        transfer=page.evaluate_handle("b64=>{const t=new DataTransfer();t.items.add(new File([Uint8Array.from(atob(b64),c=>c.charCodeAt(0))],'query.jpg',{type:'image/jpeg'}));return t;}",encoded)
        page.locator('#imageDrop').dispatch_event('drop',dict(dataTransfer=transfer));expect(page.locator('#imagePreview')).to_be_visible();page.locator('#searchImage').click();ready(page);assert page.locator('.product-card').count()>0
        page.close();return 'Browser DataTransfer drop, actual JPEG bytes, preview, real SigLIP/API results.'
    check('Image drag/drop invokes real image search',drag)
    context.close();browser.close()
    def recording():
        wav=str(ROOT/'docs/evaluation/voice-audio-v1/S07.wav')
        browser=p.chromium.launch(args=['--use-fake-device-for-media-stream','--use-fake-ui-for-media-stream',f'--use-file-for-fake-audio-capture={wav}'])
        context=browser.new_context(permissions=['microphone'],viewport=dict(width=390,height=844),reduced_motion='reduce')
        page=context.new_page();page.goto('http://localhost:18080');ready(page);page.locator('#voiceMode').click();page.locator('#recordAudio').click();expect(page.locator('#stopAudio')).to_be_visible();page.wait_for_timeout(6500);page.locator('#stopAudio').click();expect(page.locator('#transcriptForm')).to_be_visible(timeout=65000)
        transcript=page.locator('#transcript').input_value();assert transcript.strip();shot(page,'15-mobile-recording-review');assert page.evaluate('document.documentElement.scrollWidth<=innerWidth')
        context.close();browser.close();return dict(transcript=transcript,mediaRecorder='real WebM/Opus browser encoding',input='virtual microphone replaying S07.wav, not a human live-mic quality trial',asr='real faster-whisper')
    check('Microphone MediaRecorder stop/transcribe/review on mobile',recording)
