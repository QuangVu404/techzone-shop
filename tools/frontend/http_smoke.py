"""Real same-origin HTTP smoke; only isolated frontend harness DB/container."""
from pathlib import Path
import urllib.request,urllib.error,json,uuid,time
from runtime import ROOT,OUT,sql
REPORT=ROOT/'out/reports/frontend/http-smoke.json';BASE='http://localhost:18080';rows=[]
def call(name,path,expected,method='GET',body=None,headers=None,base=BASE):
    start=time.perf_counter();h=headers or {}
    if isinstance(body,dict):body=json.dumps(body).encode();h={**h,'Content-Type':'application/json'}
    request=urllib.request.Request(base+path,data=body,method=method,headers=h)
    try:
        with urllib.request.urlopen(request,timeout=65) as response:status=response.status;data=response.read()
    except urllib.error.HTTPError as error:status=error.code;data=error.read()
    value=json.loads(data) if data else None
    rows.append(dict(name=name,method=method,path=path,expected=expected,actual=status,passed=status==expected,seconds=round(time.perf_counter()-start,3)))
    REPORT.write_text(json.dumps(rows,ensure_ascii=False,indent=2),encoding='utf8')
    assert status==expected,(name,status,value)
    return value
def media(name,path,part,file,expected):
    boundary='techzone-smoke-'+uuid.uuid4().hex
    data=file.read_bytes() if isinstance(file,Path) else file
    body=(f'--{boundary}\r\nContent-Disposition: form-data; name="{part}"; filename="sample.bin"\r\nContent-Type: application/octet-stream\r\n\r\n'.encode()+data+f'\r\n--{boundary}--\r\n'.encode())
    return call(name,path,expected,'POST',body,{'Content-Type':f'multipart/form-data; boundary={boundary}'})
call('public capabilities','/api/storefront/config',200)
detail=call('current product detail','/api/products/2001',200);assert detail['availability'] and 'images' in detail and 'sources' in detail
compare=call('independent known/verified compare','/api/products/compare?variantId=3001&variantId=3002',200)
assert any(not v['known'] and not v['verified'] for row in compare['specificationRows'] for v in row['values'])
call('public recommendation','/api/products/variants/3001/recommendations?context=public',200)
call('unauthenticated cart','/api/cart',401)
call('suspended customer','/api/cart',403,headers={'X-TechZone-Test-Subject':'demo-customer-suspended'})
call('missing/hidden detail','/api/products/2006',404)
call('invalid filter','/api/products?ramMin=not-a-number',400)
auth={'X-TechZone-Test-Subject':'demo-customer-active'}
call('overstock cart','/api/cart/items',409,'POST',{'variantId':3001,'quantity':999999},auth)
before=sql('select count(*) from sales_order')
call('nested checkout invalid','/api/checkout',400,'POST',{'recipientName':{'displayName':' '},'shippingContact':{'phoneNumber':'x','addressLine':'x','countryCode':'VN'},'paymentMethod':'CARD','expectedTotal':1},{**auth,'Idempotency-Key':str(uuid.uuid4())})
assert before==sql('select count(*) from sales_order')
media('real local ASR','/api/products/search/voice/transcriptions','audio',ROOT/'docs/evaluation/voice-audio-v1/S07.wav',200)
media('empty audio','/api/products/search/voice/transcriptions','audio',b'',422)
media('unrecognized audio','/api/products/search/voice/transcriptions','audio',b'not audio',415)
media('real local visual search','/api/products/search/image','image',ROOT/'docs/evaluation/image-assets-v1/T_PX8.jpg',200)
media('empty image','/api/products/search/image','image',b'',422)
media('unrecognized image','/api/products/search/image','image',b'<svg></svg>',415)
media('oversize image','/api/products/search/image','image',b'x'*(8*1024*1024+1),413)
call('production rejects spoofed test subject','/api/cart',401,headers=auth,base='http://localhost:18081')
print(json.dumps(dict(passed=len(rows),failed=sum(not row['passed'] for row in rows))))
