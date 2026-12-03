"""Real account/cart request while the Bootstrap modal is still opening (autofill/Enter).

No ASR/gateway/catalog mocks. Also verifies that a previous close callback cannot
hide the next account dialog. Uses only the isolated test runtime.
"""
from pathlib import Path
import json,os,uuid
ROOT=Path(__file__).resolve().parents[2];E=ROOT/'out/reports/frontend'
os.environ['PLAYWRIGHT_BROWSERS_PATH']=str(ROOT/'out/playwright-browsers')
from playwright.sync_api import sync_playwright,expect
from runtime import sql
cases=[];errors=[]
subject='frontend-modal-'+uuid.uuid4().hex[:12]
sql(f"with u as(insert into app_user(user_id,email,created_at,updated_at) values(nextval('techzone_id_seq'),'modal@example.test',now(),now()) returning user_id),c as(insert into customer select user_id from u returning customer_id) insert into user_account select customer_id,'{subject}','ACTIVE' from c;")
with sync_playwright() as p:
    browser=p.chromium.launch();context=browser.new_context(viewport=dict(width=1280,height=900),reduced_motion='no-preference');page=context.new_page();page.on('pageerror',lambda e:errors.append(str(e)))
    try:
        page.goto('http://localhost:18080');expect(page.locator('#catalog')).to_have_attribute('aria-busy','false',timeout=65000)
        # Check hidden OIDC controls too: valid UTF-8 can still contain lost accents as ASCII '?'.
        expect(page.locator('#oidcLogin')).to_have_text('Đăng nhập / Đăng ký')
        expect(page.locator('#oidcLogout')).to_have_text('Đăng xuất')
        page.evaluate("subject=>{document.querySelector('#authButton').click();document.querySelector('#credential').value=subject;document.querySelector('#authForm').requestSubmit();}",subject)
        expect(page.locator('#authButton')).to_have_text('Đã kết nối',timeout=10000)
        # The backdrop can finish opening after the fast backend request already returned.
        page.wait_for_timeout(600)
        try:expect(page.locator('#authModal')).not_to_be_visible(timeout=2500)
        except Exception:
            cases.append(dict(name='Fast successful authentication closes an opening modal',status='FAIL',accountAuthenticated=True,modalStillVisible=True))
            page.screenshot(path=str(E/'auth-modal-opening-failure.png'),full_page=True);raise
        cases.append(dict(name='Fast successful authentication closes an opening modal',status='PASS'))
        page.locator('#authButton').click();expect(page.locator('#authModal')).to_be_visible();page.wait_for_timeout(600)
        expect(page.locator('#authModal')).to_be_visible()
        page.get_by_role('button',name='Đóng tài khoản',exact=True).click();expect(page.locator('#authModal')).not_to_be_visible()
        cases.append(dict(name='Reopening account dialog is not closed by a stale callback',status='PASS'))
        assert not errors,errors
    finally:
        E.mkdir(parents=True,exist_ok=True)
        (E/'browser-auth-modal-results.json').write_text(json.dumps(dict(cases=cases,pageErrors=errors),ensure_ascii=False,indent=2),encoding='utf8');context.close();browser.close()
print('Authentication modal groups PASS:',len(cases))
