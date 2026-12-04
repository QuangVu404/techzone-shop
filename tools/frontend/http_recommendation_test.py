"""Real E5 UC12 and real offline fallback over the owned regression fixture."""
from pathlib import Path
import json,time,urllib.request

ROOT=Path(__file__).resolve().parents[2]
E=ROOT/'out/reports/frontend'
expected=globals()['EXPECTED_STRATEGY']
name=globals()['EVIDENCE_NAME']
start=time.monotonic()
with urllib.request.urlopen('http://127.0.0.1:18080/api/products/variants/3001/recommendations',timeout=30) as response:
    assert response.status==200
    result=json.load(response)
elapsed=(time.monotonic()-start)*1000
assert result['strategy']==expected,result
assert [i['variantId'] for i in result['items']]==[3004],result
assert result['items'][0]['reason'] and result['items'][0]['verifiedAt']
if expected=='RANKING':
    assert 'intfloat/multilingual-e5-small@fd1525a9fd15316a2d503bf26ab031a61d056e98' in result['modelVersion']
else:
    assert result['modelVersion'] is None
E.mkdir(parents=True,exist_ok=True)
(E/name).write_text(json.dumps(dict(status='PASS',expected=expected,elapsedMs=round(elapsed,3),response=result),ensure_ascii=False,indent=2),encoding='utf8')
print('PASS actual recommendation HTTP:',expected,flush=True)
