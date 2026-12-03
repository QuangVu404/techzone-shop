"""Run after the main browser suite has stopped the real local AI workers."""
import urllib.request,urllib.error,uuid,json
from runtime import ROOT
rows=[];base='http://localhost:18080';boundary='fault-'+uuid.uuid4().hex
for part,path,file in [('audio','/api/products/search/voice/transcriptions',ROOT/'docs/evaluation/voice-audio-v1/S07.wav'),('image','/api/products/search/image',ROOT/'docs/evaluation/image-assets-v1/T_PX8.jpg')]:
    body=(f'--{boundary}\r\nContent-Disposition: form-data; name="{part}"; filename="sample.bin"\r\n\r\n'.encode()+file.read_bytes()+f'\r\n--{boundary}--\r\n'.encode())
    req=urllib.request.Request(base+path,data=body,headers={'Content-Type':'multipart/form-data; boundary='+boundary})
    try:
        urllib.request.urlopen(req,timeout=60)
        raise AssertionError('Expected unavailable503')
    except urllib.error.HTTPError as error:
        assert error.code==503,(error.code,error.read())
        rows.append(dict(path=path,status=error.code,body=json.loads(error.read())))
with urllib.request.urlopen(base+'/api/products?query=TZ-ATLAS-16-512',timeout=10) as response:
    assert response.status==200
    rows.append(dict(path='/api/products?query=TZ-ATLAS-16-512',status=response.status))
(ROOT/'out/reports/frontend/http-fault-smoke.json').write_text(json.dumps(rows,indent=2),encoding='utf8')
print('3 actual fault/fallback HTTP checks passed')
