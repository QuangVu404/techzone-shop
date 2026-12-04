"""Versioned isolated collaborative demo: no orders or inventory mutations."""
import json
import re
import urllib.parse
import urllib.request

USERNAME = 'demo-cf@techzone.invalid'
PASSWORD = 'DemoTechZone2026!'


def ensure_user(main):
    # Realm import skips existing realms; add only the missing dedicated identity.
    form = urllib.parse.urlencode(dict(grant_type='password', client_id='admin-cli',
        username=main.settings['owner_username'], password=main.settings['owner_password'])).encode()
    request = urllib.request.Request(main.url('/realms/master/protocol/openid-connect/token', auth=True), data=form)
    with urllib.request.urlopen(request, timeout=20) as response:
        token = json.load(response)['access_token']

    def admin(path, body=None):
        request = urllib.request.Request(main.url('/admin/realms/techzone/users' + path, auth=True),
            data=None if body is None else json.dumps(body).encode(),
            headers={'Authorization': 'Bearer ' + token, 'Content-Type': 'application/json'})
        with urllib.request.urlopen(request, timeout=20) as response:
            return json.load(response) if response.status != 201 else None

    query = '?exact=true&username=' + urllib.parse.quote(USERNAME)
    users = admin(query)
    if not users:
        admin('', dict(username=USERNAME, email=USERNAME, enabled=True, emailVerified=True,
            firstName='Demo', lastName='Collaborative', credentials=[dict(type='password', value=PASSWORD, temporary=False)]))
        users = admin(query)
    if len(users) != 1 or users[0].get('email') != USERNAME or not users[0].get('enabled'):
        raise RuntimeError('Collaborative demo identity changed; refusing to overwrite it')
    subject = users[0]['id']
    if not re.fullmatch(r'[a-zA-Z0-9-]{1,255}', subject):
        raise RuntimeError('Invalid demo subject')
    return subject


def prepare(main, root, state, save, sha):
    subject = ensure_user(main)
    manifest = root / 'data/demo/collaborative-demo-v1.json'
    signature = dict(sha256=sha(manifest), subject=subject, version=1)
    journal = state / 'collaborative-demo-v1.json'
    if journal.exists():
        if json.loads(journal.read_text('utf8')) != signature:
            raise RuntimeError('Collaborative fixture changed; use a new version instead of reseeding')
        print('Collaborative demo: CURRENT (consent/history preserved)', flush=True)
        return
    data = json.loads(manifest.read_text('utf8'))
    if data['purpose'] != 'SYNTHETIC_TEST' or data['demoUsername'] != USERNAME:
        raise RuntimeError('Invalid collaborative DEMO fixture')
    if len(data['targetEvents']) != 1 or data['targetEvents'][0].get('eventType') not in ('VIEW','ADD_TO_CART'):
        raise RuntimeError('Invalid collaborative target event')
    payload = json.dumps(data, ensure_ascii=True).replace("'", "''")
    sql = """BEGIN;
    DO $cf_demo$
    DECLARE target bigint; variant bigint; item jsonb; seed jsonb := '__PAYLOAD__'::jsonb;
      started timestamp := timezone('UTC',clock_timestamp());
    BEGIN
      IF NOT EXISTS(SELECT 1 FROM catalog_environment WHERE singleton AND environment='DEMO') THEN
        RAISE EXCEPTION 'Collaborative demo requires the isolated DEMO database';
      END IF;
      SELECT user_id INTO target FROM user_account WHERE auth_subject='__SUBJECT__';
      IF target IS NULL THEN
        target := nextval('techzone_id_seq');
        INSERT INTO app_user(user_id,email,created_at,updated_at) VALUES(target,'demo-cf@techzone.invalid',started,started);
        INSERT INTO customer(customer_id) VALUES(target);
        INSERT INTO user_account(user_id,auth_subject,account_status) VALUES(target,'__SUBJECT__','ACTIVE');
        INSERT INTO user_account_role(user_id,role_code) VALUES(target,'CUSTOMER');
      END IF;
      IF EXISTS(SELECT 1 FROM personalization_profile WHERE customer_id=target) THEN
        IF NOT EXISTS(SELECT 1 FROM personalization_profile WHERE customer_id=target AND purpose='SYNTHETIC_TEST') THEN
          RAISE EXCEPTION 'Refusing to replace an existing real personalization profile';
        END IF;
        RETURN;
      END IF;
      INSERT INTO personalization_profile VALUES(target,true,started,started,'SYNTHETIC_TEST');
      FOR item IN SELECT value FROM jsonb_array_elements(seed->'targetEvents') LOOP
        SELECT variant_id INTO STRICT variant FROM product_variant WHERE sku=item->>'sku';
        IF item->>'eventType' NOT IN ('VIEW','ADD_TO_CART') THEN RAISE EXCEPTION 'Invalid fixture event'; END IF;
        INSERT INTO interaction_event(event_id,variant_id,event_type,event_source,consent_scope,occurred_at,customer_id,event_key)
        VALUES(nextval('techzone_id_seq'),variant,item->>'eventType','DEMO_FIXTURE','PERSONALIZATION',started,target,
          '77777777-7777-4777-8777-777777777777');
      END LOOP;
    END $cf_demo$;
    COMMIT;""".replace('__PAYLOAD__', payload).replace('__SUBJECT__', subject)
    main.sql(sql)
    save(journal, signature)
    print('Collaborative demo: READY (synthetic history; no orders or stock mutations)', flush=True)
