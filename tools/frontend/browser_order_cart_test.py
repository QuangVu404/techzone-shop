"""Real checkout/cart reads after a terminal order, including delayed previous-owner reads.

Run through the isolated regression runtime with the SUCCESS test gateway at port18080.
No fabricated order/cart responses; routing only delays an actual backend response.
"""
from pathlib import Path
import json,os,uuid
ROOT=Path(__file__).resolve().parents[2];E=ROOT/'out/reports/frontend'
os.environ['PLAYWRIGHT_BROWSERS_PATH']=str(ROOT/'out/playwright-browsers')
from playwright.sync_api import sync_playwright,expect
from runtime import sql

BASE='http://localhost:18080';cases=[];errors=[]
def customer():
    subject='frontend-order-cart-'+uuid.uuid4().hex[:12]
    sql(f"with u as (insert into app_user(user_id,email,created_at,updated_at) values(nextval('techzone_id_seq'),'order-cart@example.test',now(),now()) returning user_id), c as (insert into customer select user_id from u returning customer_id) insert into user_account select customer_id,'{subject}','ACTIVE' from c;")
    return subject
def login(page,subject):
    page.locator('#authButton').click()
    page.wait_for_function("document.querySelector('#authModal').classList.contains('show') && !document.querySelector('#authModal .modal-dialog').getAnimations().some(a=>a.playState==='running')")
    page.locator('#credential').fill(subject);page.locator('#authForm').evaluate('(f)=>f.requestSubmit()')
    expect(page.locator('#authModal')).not_to_be_visible(timeout=15000)
def backend_cart(page,subject):
    response=page.request.get(BASE+'/api/cart',headers={'X-TechZone-Test-Subject':subject});assert response.status==200
    return response.json()
def quantity(cart):return sum(item['quantity'] for item in cart['items'])
def add(page):
    page.locator('header a.brand[href="#catalog"]').click();page.locator('#query').fill('TZ-ATLAS-16-512');page.locator('#searchForm').evaluate('(f)=>f.requestSubmit()')
    expect(page.locator('#catalog')).to_have_attribute('aria-busy','false',timeout=65000)
    page.locator('[data-variant-id="3001"] .add-cart').click()

with sync_playwright() as p:
    browser=p.chromium.launch();context=browser.new_context(viewport=dict(width=1365,height=1000),reduced_motion='reduce');page=context.new_page()
    page.on('pageerror',lambda e:errors.append(str(e)))
    try:
        owner=customer();other=customer();page.goto(BASE)
        expect(page.locator('#catalog')).to_have_attribute('aria-busy','false',timeout=65000)
        login(page,owner);add(page);expect(page.locator('#cartCount')).to_have_text('1')
        page.locator('header a[href="#cart"]').click();expect(page.locator('#checkoutForm')).to_be_visible()
        for key,value in dict(displayName='Khách kiểm thử',phoneNumber='0900000001',addressLine='12 Test',countryCode='VN').items():page.locator('#'+key).fill(value)
        page.locator('#paymentMethod').select_option('CARD');reads=[]
        page.on('response',lambda response:reads.append(response.status) if response.url==BASE+'/api/cart' else None)
        page.locator('#checkoutForm button[type=submit]').click();expect(page.locator('#orderState')).to_have_text('Đã xác nhận',timeout=20000)
        order=int(page.locator('#orderId').input_value());expect(page.locator('#cartCount')).to_have_text('0',timeout=10000)
        cart=backend_cart(page,owner);assert quantity(cart)==0 and cart['subtotal']==0 and 200 in reads
        assert sql(f'select order_status from sales_order where order_id={order}')=='CONFIRMED'
        cases.append(dict(name='Immediate confirmation reloads backend cart before navigation',status='PASS',orderId=order,backendQuantity=0,headerQuantity=0,backendSubtotal=cart['subtotal']))
        page.screenshot(path=str(E/'order-confirmed-cart-zero.png'),full_page=True)

        add(page);expect(page.locator('#cartCount')).to_have_text('1')
        page.evaluate('id=>location.hash="order/"+id',order);expect(page.locator('#orderState')).to_have_text('Đã xác nhận')
        expect(page.locator('#cartCount')).to_have_text('1');cart=backend_cart(page,owner);assert quantity(cart)==1 and cart['subtotal']==23990000
        cases.append(dict(name='Viewing an older confirmed order preserves new cart contents',status='PASS',backendQuantity=1,headerQuantity=1,backendSubtotal=cart['subtotal']))

        response=page.request.post(BASE+'/api/cart/items',headers={'X-TechZone-Test-Subject':other},data=dict(variantId=3001,quantity=2));assert response.status==200
        held={}
        def delay_old_owner(route):
            if route.request.headers.get('x-techzone-test-subject')==owner and not held:
                response=route.fetch();assert response.status==200;held.update(route=route,response=response)
            else:route.continue_()
        page.route('**/api/cart',delay_old_owner)
        page.get_by_role('button',name='Cập nhật trạng thái',exact=True).click()
        for _ in range(100):
            if held:break
            page.wait_for_timeout(30)
        assert held,'Terminal order refresh must read the current backend cart'
        page.locator('#authButton').click();page.locator('#signOut').click();page.get_by_role('button',name='Đóng tài khoản',exact=True).click()
        expect(page.locator('#authModal')).not_to_be_visible();login(page,other)
        expect(page.locator('#cartCount')).to_have_text('2',timeout=10000)
        held['route'].fulfill(response=held['response']);page.unroute('**/api/cart');page.wait_for_timeout(500)
        expect(page.locator('#cartCount')).to_have_text('2');cart=backend_cart(page,other);assert quantity(cart)==2 and cart['subtotal']==47980000
        cases.append(dict(name='Late confirmation cart read cannot overwrite a new identity',status='PASS',backendQuantity=2,headerQuantity=2,backendSubtotal=cart['subtotal']))
        assert not errors,errors
    finally:
        E.mkdir(parents=True,exist_ok=True)
        (E/'browser-order-cart-results.json').write_text(json.dumps(dict(cases=cases,pageErrors=errors),ensure_ascii=False,indent=2),encoding='utf8')
        context.close();browser.close()
print('Order/cart browser groups PASS:',len(cases))
