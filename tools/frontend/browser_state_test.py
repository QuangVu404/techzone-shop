"""Focused browser regression: untrusted catalog text and identity/order state transitions."""
from pathlib import Path
import os,json,time
ROOT=Path(__file__).resolve().parents[2];E=ROOT/'out/reports/frontend'
os.environ['PLAYWRIGHT_BROWSERS_PATH']=str(ROOT/'out/playwright-browsers')
from playwright.sync_api import sync_playwright,expect
from runtime import sql
results=[]
def customer(label):
    subject='frontend-state-'+label+'-'+str(int(time.time()))
    sql(f"with u as (insert into app_user(user_id,email,created_at,updated_at) values(nextval('techzone_id_seq'),'state@example.test',now(),now()) returning user_id), c as (insert into customer select user_id from u returning customer_id) insert into user_account select customer_id,'{subject}','ACTIVE' from c;")
    return subject
def ready(page):expect(page.locator('#catalog')).to_have_attribute('aria-busy','false',timeout=65000)
def query(page,text):page.locator('#query').fill(text);page.locator('#searchForm').evaluate('(f)=>f.requestSubmit()');ready(page)
with sync_playwright() as p:
    browser=p.chromium.launch();context=browser.new_context(viewport=dict(width=1280,height=1000),reduced_motion='reduce');page=context.new_page();errors=[];page.on('pageerror',lambda e:errors.append(str(e)));page.goto('http://localhost:18080');ready(page)
    before=sql("select encode(convert_to(description,'UTF8'),'base64') from product where product_id=2002").replace('\n','')
    try:
        sql("update product set description='<img src=x onerror=window.XSS=1><script>window.XSS=1</script>' where product_id=2002")
        query(page,'TZ-NOVA-X-256');page.locator('[data-variant-id="3003"]').get_by_role('button',name='Xem chi tiết').click();expect(page.locator('#detailVariant')).to_be_visible()
        expect(page.locator('#productModalBody')).to_contain_text('<img src=x onerror=window.XSS=1>')
        assert page.locator('#productModalBody img[src=x],#productModalBody script').count()==0
        assert not page.evaluate('window.XSS===1');results.append(dict(name='Persisted catalog XSS is text only',status='PASS'))
    finally:sql(f"update product set description=convert_from(decode('{before}','base64'),'UTF8') where product_id=2002")
    page.get_by_role('button',name='Đóng chi tiết',exact=True).click();expect(page.locator('#productModal')).not_to_be_visible()
    a=customer('A');b=customer('B')
    # Deliberately resolve the first WebCrypto scope later than the second. Both identities are real accounts.
    page.evaluate("""() => {const original=crypto.subtle.digest.bind(crypto.subtle);let n=0;window.originalDigest=original;crypto.subtle.digest=async (...args)=>{const v=await original(...args);if(++n===1)await new Promise(r=>setTimeout(r,200));return v;};} """)
    page.locator('#authButton').click();page.locator('#credential').fill(a);page.locator('#authForm').evaluate('(f)=>f.requestSubmit()');page.locator('#credential').fill(b);page.locator('#authForm').evaluate('(f)=>f.requestSubmit()');expect(page.locator('#authModal')).not_to_be_visible(timeout=15000)
    query(page,'TZ-NOVA-X-256');page.locator('[data-variant-id="3003"] .add-cart').click();expect(page.locator('#cartCount')).to_have_text('1');page.locator('header a[href="#cart"]').click();expect(page.locator('#checkoutForm')).to_be_visible()
    for key,value in dict(displayName='Người nhận Test',phoneNumber='0900000001',addressLine='12 Test',countryCode='VN').items():page.locator('#'+key).fill(value)
    page.locator('#checkoutForm button[type=submit]').click();expect(page.locator('#orderState')).to_have_text('Đang chờ thanh toán',timeout=20000)
    expect(page.locator('#nextAction')).to_contain_text('test://payment/')
    scope=page.evaluate("async subject=>Array.from(new Uint8Array(await window.originalDigest('SHA-256',new TextEncoder().encode('test:'+subject))),b=>b.toString(16).padStart(2,'0')).join('')",b)
    saved=page.evaluate("JSON.parse(sessionStorage.getItem('techzone.checkout.v1'))");assert saved['scope']==scope
    owner=sql(f"select a.auth_subject from sales_order o join user_account a on a.user_id=o.customer_id where o.order_id={saved['orderId']}");assert owner==b
    # GET/replay restore provider-attested continuation. Expire only the test provider's action,
    # keeping reservation deadline unchanged; refreshed UI must discard the expired instruction.
    sql(f"update sales_order set created_at=created_at-interval '11 minutes' where order_id={saved['orderId']}")
    expect(page.locator('#nextAction')).to_have_count(0,timeout=12000);expect(page.locator('#orderContent')).to_contain_text('Phản hồi hiện tại chưa có hướng dẫn')
    try:
        sql(f"update user_account set account_status='SUSPENDED' where auth_subject='{b}'")
        expect(page.locator('#orderStatus')).to_contain_text('không có quyền',timeout=12000);expect(page.locator('#orderContent')).to_be_empty()
    finally:sql(f"update user_account set account_status='ACTIVE' where auth_subject='{b}'")
    page.locator('#authButton').click();page.locator('#credential').fill(a);page.locator('#authForm').evaluate('(f)=>f.requestSubmit()');expect(page.locator('#authModal')).not_to_be_visible(timeout=15000)
    expect(page.locator('#orderStatus')).to_contain_text('Không tìm thấy dữ liệu',timeout=10000);expect(page.locator('#orderContent')).to_be_empty()
    # Keep a real old-order response in flight while the user looks up a different/missing order.
    delayed=[];page.route(f"**/api/orders/{saved['orderId']}",lambda route:delayed.append(route),times=1)
    page.locator('#authButton').click();page.locator('#credential').fill(b);page.locator('#authForm').evaluate('(f)=>f.requestSubmit()');expect(page.locator('#authModal')).not_to_be_visible(timeout=15000)
    page.wait_for_function('document.querySelector("#orderStatus").textContent.includes("Đang tải")')
    assert delayed
    page.evaluate("location.hash='order/1'");expect(page.locator('#orderStatus')).to_contain_text('Không tìm thấy dữ liệu',timeout=10000)
    response=delayed[0].fetch();assert response.status==200;delayed[0].fulfill(response=response)
    page.wait_for_timeout(500);expect(page.locator('#orderContent')).to_be_empty();expect(page.locator('#orderStatus')).to_contain_text('Không tìm thấy dữ liệu')
    results.append(dict(name='Overlapping identity scopes, real provider action/null and revoked/foreign owner polling',status='PASS',orderId=saved['orderId'],identityScopeMatchesActualOwner=True,staleNextActionRemoved=True,privateViewClearedOn403=True,foreignExistingOrderReturns404=True,lateOldOrderResponseIgnored=True))
    assert not errors,errors
    (E/'browser-state-results.json').write_text(json.dumps(dict(cases=results,pageErrors=errors),ensure_ascii=False,indent=2),encoding='utf8')
    context.close();browser.close()
print(json.dumps(dict(passed=len(results),failed=0)))
