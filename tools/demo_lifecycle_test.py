"""Owned DEMO fault/restart acceptance. Keeps all data; no development/main access."""
from pathlib import Path
import argparse,json,os,subprocess,time,sys

ROOT=Path(__file__).resolve().parents[1]
os.environ['PLAYWRIGHT_BROWSERS_PATH']=str(ROOT/'out/playwright-browsers')
from playwright.sync_api import sync_playwright,expect
import primary


def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--evidence-dir',type=Path,required=True);a=p.parse_args()
    e=a.evidence_dir.resolve()
    if not e.is_relative_to(ROOT/'out/reports') or e.exists():raise ValueError('Use a new evidence directory')
    e.mkdir(parents=True);rows=[]
    args=argparse.Namespace(action='start',http_port=0,auth_port=0,model_root='')
    stack=primary.Main(args);stack.check_ownership()
    def check(name,fn):
        try:
            detail=fn();rows.append(dict(name=name,status='PASS',detail=detail));print('PASS '+name,flush=True)
        except Exception as error:
            rows.append(dict(name=name,status='FAIL',error=str(error)));raise
        finally:(e/'results.json').write_text(json.dumps(rows,ensure_ascii=False,indent=2),encoding='utf8')
    def action(name):
        with (e/(name+'-'+str(time.time_ns())+'.log')).open('w',encoding='utf8') as log:
            r=subprocess.run([sys.executable,ROOT/'tools/primary.py',name],stdout=log,stderr=log,cwd=ROOT)
        assert r.returncode==0,name+' failed; inspect evidence log'
    def snapshot():
        return stack.sql("select json_build_object('variants',(select count(*) from product_variant),'orders',(select count(*) from sales_order),'payments',(select count(*) from payment),'stock',(select sum(available_qty) from inventory_balance),'outbox',(select count(*) from confirmation_notification))")
    def repeated_start():
        before=snapshot();action('start');action('start');assert snapshot()==before
        return json.loads(before)
    check('Repeated one-command startup does not duplicate or reset data',repeated_start)
    def restart():
        before=snapshot();action('stop');assert all(r.get('State')!='running' for r in stack.containers())
        action('start');assert snapshot()==before
        return json.loads(before)
    check('Full stop/start retains stock, orders, attempts, outbox and models',restart)
    with sync_playwright() as pw:
        browser=pw.chromium.launch();page=browser.new_page();tokens={}
        def response(r):
            if '/protocol/openid-connect/token' in r.url and r.status==200:tokens.update(r.json())
        page.on('response',response);page.goto(stack.url('/'));expect(page.locator('#catalog')).to_have_attribute('aria-busy','false',timeout=65000)
        page.locator('#authButton').click();page.locator('#oidcLogin').click();page.locator('#username').fill('demo2@techzone.invalid');page.locator('#password').fill('DemoTechZone2026!');page.locator('#kc-login').click();expect(page.locator('#authButton')).to_have_text('Đã kết nối',timeout=45000)
        def api(path,method='GET',data=None,key=None):
            headers={'Authorization':'Bearer '+tokens['access_token']}
            if key:headers['Idempotency-Key']=key
            return page.request.fetch(stack.url(path),method=method,data=data,headers=headers)
        def crash_recovery():
            cart=api('/api/cart').json();assert cart['status']=='OPEN'
            for item in cart['items']:assert api('/api/cart/items/'+str(item['variantId']),'DELETE').status==200
            phone_vid=page.request.get(stack.url('/api/products?query=TZ-PHO-5B50B48FB9')).json()['items'][0]['variantId']
            assert api('/api/cart/items','POST',dict(variantId=phone_vid,quantity=1)).status==200
            body=dict(recipientName=dict(displayName='Recovery Demo'),shippingContact=dict(phoneNumber='0900000001',addressLine='12 Demo',countryCode='VN'),paymentMethod='BANK_TRANSFER',expectedTotal=api('/api/cart').json()['subtotal'])
            key='demo-crash-'+str(time.time_ns());r=api('/api/checkout','POST',body,key);assert r.status==202
            oid=r.json()['orderId'];stack.check_ownership();stack.dc('kill','-s','SIGKILL','app',name='acceptance-crash')
            assert stack.sql('select order_status from sales_order where order_id='+str(oid))=='PENDING_PAYMENT'
            action('start')
            deadline=time.monotonic()+30
            while time.monotonic()<deadline:
                order=api('/api/orders/'+str(oid)).json()
                delivered=stack.sql('select notification_status from confirmation_notification where order_id='+str(oid))
                if order['status']=='CONFIRMED' and delivered=='SENT':break
                time.sleep(1)
            assert order['status']=='CONFIRMED' and delivered=='SENT'
            assert stack.sql('select count(*) from payment where order_id='+str(oid))=='1'
            assert api('/api/checkout','POST',body,key).json()['orderId']==oid
            inbox=stack.dc('exec','-T','app','cat','/data/notification-inbox/order-'+str(oid)+'.txt',capture=True,name='acceptance-inbox').stdout
            assert 'CONFIRMED' in inbox and 'order-confirmed:'+str(oid) in inbox
            return dict(orderId=oid,killedWhilePending=True,recoveredByScheduler=True,oneAttempt=True,notification='SENT')
        check('Actual backend crash recovers saved payment and local confirmation',crash_recovery)
        def notification():
            ids=stack.sql("select order_id from sales_order where order_status='CONFIRMED' order by order_id").splitlines()
            assert len(ids)>=4
            assert stack.sql("select count(*) from confirmation_notification where notification_status='SENT'")==str(len(ids))
            def digests():return stack.dc('exec','-T','app','sh','-c','sha256sum /data/notification-inbox/order-*.txt',capture=True,name='inbox-digests').stdout
            before=digests();stack.dc('restart','app',name='notification-restart');stack.wait(lambda:stack.http(stack.url('/api/storefront/config')),'Restarted app')
            time.sleep(6);assert digests()==before
            return dict(delivered=len(ids),unchangedAfterRestart=True,duplicateFiles=False)
        check('FR12 durable local inbox deduplicates across restart',notification)
        def outages():
            stack.check_ownership();stack.dc('stop','text','voice','image',name='acceptance-ai-stop')
            keyword=page.request.get(stack.url('/api/products?query=TZ-CMP-5EC1B11CF6'));assert keyword.status==200
            data=keyword.json();assert data['total'] is not None
            audio=page.request.post(stack.url('/api/products/search/voice/transcriptions'),multipart={'audio':dict(name='query.wav',mimeType='audio/wav',buffer=(ROOT/'docs/evaluation/voice-audio-v1/S07.wav').read_bytes())},timeout=65000)
            image=page.request.post(stack.url('/api/products/search/image'),multipart={'image':dict(name='query.jpg',mimeType='image/jpeg',buffer=(ROOT/'docs/evaluation/image-assets-v1/T_PX8.jpg').read_bytes())},timeout=65000)
            assert audio.status==503 and image.status==503
            action('start');assert stack.http(stack.url('/api/storefront/readiness'))['status']=='READY'
            return dict(keyword=keyword.status,voiceUnavailable=audio.status,imageUnavailable=image.status,recovered='READY')
        check('Real AI outages keep keyword usable; one command restores all workers',outages)
        browser.close()
    print('PASS demo lifecycle: '+str(len(rows)),flush=True)

if __name__=='__main__':main()
