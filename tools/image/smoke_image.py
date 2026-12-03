"""Real multipart/media/native model acceptance. No database writes or catalog-image mutations."""
import argparse,io,json,sys,time,tempfile,urllib.error,urllib.request
from pathlib import Path
from types import SimpleNamespace
from PIL import Image
from evaluate_image import request_image,get
from model_server import Engine
from test_pixels import oversized_header

ROOT=Path(__file__).resolve().parents[2]


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--url',default='http://127.0.0.1:18080')
    parser.add_argument('--output',type=Path,required=True)
    parser.add_argument('--model-dir',type=Path,default=ROOT/'out/models/siglip-base-patch16-224')
    parser.add_argument('--query-temp-dir',type=Path)
    args=parser.parse_args();checks=[]
    with tempfile.TemporaryDirectory(prefix='image-smoke-',dir=ROOT/'out') as temp:
        assert Path(temp).resolve().is_relative_to((ROOT/'out').resolve())
        file=Path(temp)/'probe.jpg'
        def check(name,bytes_,status,filters=None):
            file.write_bytes(bytes_);start=time.perf_counter()
            try:value=request_image(args.url,file,filters);actual=200
            except urllib.error.HTTPError as error:actual=error.code;value=json.loads(error.read())
            if actual!=status:raise AssertionError((name,actual,value))
            checks.append(dict(name=name,status=actual,latencyMs=(time.perf_counter()-start)*1000,code=value.get('code')));return value
        jpeg=(ROOT/'docs/evaluation/image-assets-v1/C_PX8_REAR.jpg').read_bytes()
        value=check('real catalog JPEG, deduplicated Product with two SKUs',jpeg,200,{'size':5})
        assert len(value['items'])==1 and len(value['items'][0]['variants'])==2 and value['total'] is None
        assert value['items'][0]['similarity']>.999 and not value['items'][0]['configurationEvidence'] and value['items'][0]['imageCredit']['attribution']
        with Image.open(io.BytesIO(jpeg)) as image:buffer=io.BytesIO();image.save(buffer,'PNG')
        check('PNG bytes with JPEG filename/MIME, same model preprocessing',buffer.getvalue(),200)
        check('empty',b'',422);check('disguised SVG',b'<svg>not a raster</svg>',415)
        check('corrupt known JPEG header',b'\xff\xd8\xffbroken',422)
        check('more than 20M decoded pixels',oversized_header(),413)
        check('actual bytes exceed 8MiB',jpeg+bytes(8*1024*1024),413)
        check('servlet multipart exceeds file/request size',jpeg+bytes(11*1024*1024),413)
        request=urllib.request.Request(args.url+'/api/products/search/image',b'--missing--\r\n',headers={'Content-Type':'multipart/form-data; boundary=missing'})
        try:urllib.request.urlopen(request,timeout=5);raise AssertionError('Missing image accepted')
        except urllib.error.HTTPError as error:assert error.code==400;checks.append(dict(name='missing part',status=error.code))
        for filters in [{'category':'Computer'},{'maxPrice':'0'},{'inStock':'true'},{'brand':'nonexistent'}]:
            result=check('live hard filter '+json.dumps(filters),jpeg,200,filters);assert result['items']==[]
        result=check('RAM/STORAGE/brand/spec select existing simulated B SKU',jpeg,200,{'ramMin':'16GB','storageMin':'512GB','brand':'Google','spec':'RAM=16'})
        assert len(result['items'])==1 and [v['sku'] for v in result['items'][0]['variants']]==['DEMO-PHOTO-PX8-B']
        page0=check('stable page0',jpeg,200,{'size':1});page1=check('stable page1',jpeg,200,{'page':1,'size':1})
        assert len(page0['items'])==1 and not page1['items'] and page1['total'] is None
        check('invalid filter rejected before retrieval',jpeg,400,{'minPrice':'bad'})
        engine=Engine(SimpleNamespace(model_dir=args.model_dir,threads=4,timeout_seconds=.000001))
        pid1=engine.process.pid;status,body=engine.encode(jpeg);assert status==503 and body['code']=='ENCODER_TIMEOUT' and not engine.process.is_alive()
        status,body=engine.encode(jpeg);pid2=engine.process.pid;assert status==503 and pid1!=pid2 and not engine.process.is_alive();engine.stop()
        checks.append(dict(name='real native SigLIP deadline kills worker and reloads next request',status=503,firstWorkerPid=pid1,secondWorkerPid=pid2))
    text=get(args.url+'/api/products?query=Acer&category=Computer&size=2')
    assert text['items'] and text['total'] is None
    checks.append(dict(name='existing real E5 Hybrid GET still available',status=200,unknownTotal=True))
    sys.path.insert(0,str(ROOT/'tools/voice'));from evaluate_voice import transcribe
    voice=transcribe(args.url,(ROOT/'docs/evaluation/voice-audio-v1/S07.wav').read_bytes())
    assert voice['requiresConfirmation'] and voice['transcription']['transcript'] and voice['transcription']['language']=='vi'
    checks.append(dict(name='existing real Whisper transcription and confirmation contract retained',status=200))
    if args.query_temp_dir:
        assert not list(args.query_temp_dir.glob('*'));checks.append(dict(name='server query-image staging empty after all paths',filesRemaining=0))
    args.output.write_text(json.dumps(dict(checks=checks),indent=2),encoding='utf8');print('PASS',len(checks),'real image/text/voice checks')


if __name__=='__main__':main()
