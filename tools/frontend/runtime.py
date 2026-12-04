"""Catalog preparation and Java service callbacks for tools/main_regression.py.

The driver injects owned database/process functions before either callback runs.
This module intentionally has no standalone launcher or default DB credential.
"""
from pathlib import Path
ROOT=Path(__file__).resolve().parents[2]
OUT=ROOT/'out/frontend'
JAVA=None

def catalog():
    crawled=['--techzone.catalog.source-key=TECHZONE_TGDD_V1',f'--techzone.catalog.source-location={(ROOT/"data/catalog/techzone-crawled-v1-snapshot.json").as_uri()}',f'--techzone.catalog.approval-location={(ROOT/"data/demo/techzone-crawled-v1-approval.json").as_uri()}']
    cli('crawled-preview','preview',crawled);cli('crawled-import','import',crawled);cli('crawled-replay','import',crawled)
    photo=['--techzone.catalog.source-key=TECHZONE_FIXTURE_V1',f'--techzone.catalog.source-location={(ROOT/"docs/evaluation/image-demo-feed-v1.json").as_uri()}',f'--techzone.catalog.approval-location={(ROOT/"docs/evaluation/image-demo-approval-v1.json").as_uri()}']
    cli('photo-preview','preview',photo);cli('photo-import','import',photo);cli('photo-replay','import',photo)
    sql("insert into app_user(user_id,created_at,updated_at) values(900001,now(),now()); insert into staff(staff_id,employee_code) values(900001,'FRONTEND-TEST'); insert into user_account(user_id,auth_subject,account_status) values(900001,'image-demo-rights-reviewer','ACTIVE'); insert into user_account_role(user_id,role_code) values(900001,'STORE_MANAGER'); select setval('techzone_id_seq',greatest((select last_value from techzone_id_seq),900001));")
    rights=[f'--techzone.catalog.image-manifest={(ROOT/"docs/evaluation/image-rights-manifest-v1.json").as_uri()}']
    cli('licensed-import','import-licensed-images',rights);cli('manifest-refresh','refresh-index');cli('text-vector-build','build-text-vectors');cli('image-vector-build','build-image-vectors')
def serve(scenario='PENDING',lookup='PENDING',jobs='false',port=18080,profile='test',ranking='false'):
    spawn('http' if port==18080 else f'http-{port}',[JAVA,'-cp',cp(),'com.techzone.bootstrap.TechZoneApplication',*[a for a in args() if not a.startswith(('--spring.profiles.active=','--techzone.jobs.enabled='))],f'--spring.profiles.active={profile}',f'--techzone.recommendation.ranking-enabled={ranking}',f'--server.port={port}','--techzone.image.enabled=true','--techzone.image.min-cosine=0.675',f'--techzone.image.temp-dir={OUT}/query-temp','--techzone.search.semantic.enabled=true','--techzone.voice.enabled=true','--techzone.voice.endpoint=http://127.0.0.1:18092',f'--techzone.voice.temp-dir={OUT}/audio-temp',f'--techzone.payment.test-gateway.scenario={scenario}',f'--techzone.payment.test-gateway.lookup-scenario={lookup}',f'--techzone.jobs.enabled={jobs}','--techzone.reconciliation.delay-ms=1000','--techzone.reconciliation.initial-delay-ms=1000',f'--techzone.notification.test-inbox={OUT}/notification-inbox'])
    wait(f'http://127.0.0.1:{port}/api/storefront/config')
