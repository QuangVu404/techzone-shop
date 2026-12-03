"""DEV-only threshold calibration then measured real HTTP SD11 test retrieval. No test-driven tuning."""
import argparse
import hashlib
import json
import math
import platform
import statistics
import time
import urllib.request
import urllib.parse
import uuid
from datetime import datetime,timezone
from pathlib import Path

ROOT=Path(__file__).resolve().parents[2]


def get(url):
    with urllib.request.urlopen(url,timeout=40) as response:return json.load(response)


def encode(endpoint,path):
    request=urllib.request.Request(endpoint+'/encode',path.read_bytes(),headers={'Content-Type':'application/octet-stream'})
    with urllib.request.urlopen(request,timeout=40) as response:return json.load(response)


def request_image(url,path,filters=None):
    boundary='image-eval-'+uuid.uuid4().hex
    body=(f'--{boundary}\r\nContent-Disposition: form-data; name="image"; filename="sample.jpg"\r\nContent-Type: image/jpeg\r\n\r\n').encode()+path.read_bytes()+f'\r\n--{boundary}--\r\n'.encode()
    request=urllib.request.Request(url+'/api/products/search/image'+('?' +urllib.parse.urlencode(filters,doseq=True) if filters else ''),body,headers={'Content-Type':'multipart/form-data; boundary='+boundary})
    with urllib.request.urlopen(request,timeout=45) as response:return json.load(response)


def metrics(keys,expected,k):
    rank=next((n+1 for n,key in enumerate(keys) if key==expected),None) if expected else None
    hit=expected in keys[:k] if expected else False
    return dict(precisionAtK=int(hit)/k if expected else None,recallAtK=int(hit) if expected else None,
                mrr=1/rank if rank else (0 if expected else None),ndcgAtK=1/math.log2(rank+1) if rank and rank<=k else (0 if expected else None),
                noMatchCorrect=not keys if expected is None else None)


def latency(values):
    ordered=sorted(values)
    return dict(medianMs=statistics.median(values),p95Ms=ordered[math.ceil(.95*len(ordered))-1],minMs=min(values),maxMs=max(values))


def load(args):
    data=json.loads(args.manifest.read_text(encoding='utf8'));index=json.loads(args.index.read_text(encoding='utf8'))
    for row in data['images']:
        if hashlib.sha256((ROOT/row['path']).read_bytes()).hexdigest()!=row['sha256']:raise ValueError('Frozen image corpus changed')
    if data['definitionSha256']!=hashlib.sha256((ROOT/'docs/evaluation/image-corpus-definition-v1.json').read_bytes()).hexdigest():raise ValueError('Frozen definition changed')
    return data,index


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('mode',choices=['calibrate','test'])
    parser.add_argument('--manifest',type=Path,default=ROOT/'docs/evaluation/image-corpus-v1.json')
    parser.add_argument('--index',type=Path,required=True)
    parser.add_argument('--encoder-url',default='http://127.0.0.1:18093')
    parser.add_argument('--url',default='http://127.0.0.1:18080')
    parser.add_argument('--calibration',type=Path,default=ROOT/'out/reports/image-calibration-v1.json')
    parser.add_argument('--output',type=Path,default=ROOT/'out/reports/image-evaluation-v1.json')
    args=parser.parse_args();data,index=load(args);payload=index['payload'];model=get(args.encoder_url+'/metadata')
    if model['modelFingerprint']!=payload['model']['modelFingerprint']:raise ValueError('Live encoder and built image index differ')
    variant_to_model={str(d['variantId']):d['sku'].split('-')[2] for d in payload['documents']}
    product_to_model={str(d['productId']):d['sku'].split('-')[2] for d in payload['documents']}
    def ranking(vector):
        scores={}
        for row in payload['rows']:
            score=max(-1,min(1,sum(a*b for a,b in zip(row['vector'],vector))))
            for product in row['products']:scores[product]=max(scores.get(product,-2),score)
        return sorted([(product_to_model[pid],score,int(pid)) for pid,score in scores.items()],key=lambda x:(-x[1],x[2]))
    if args.mode=='calibrate':
        samples=[]
        for row in data['images']:
            if row['role']!='calibration':continue
            start=time.perf_counter();encoded=encode(args.encoder_url,ROOT/row['path'])
            if encoded['modelFingerprint']!=payload['model']['modelFingerprint']:raise ValueError('Encoder changed')
            samples.append(dict(id=row['id'],expected=row['model'],ranking=ranking(encoded['vector']),encoderHttpMs=(time.perf_counter()-start)*1000))
        trials=[]
        for step in range(23):
            threshold=round(.4+.025*step,3);positives=[];negatives=[];recalls=[]
            for row in samples:
                keys=[key for key,score,pid in row['ranking'] if score>=threshold]
                if row['expected']:
                    positives.append(keys[:1]==[row['expected']]);recalls.append(row['expected'] in keys[:5])
                else:negatives.append(not keys)
            positive=sum(positives)/len(positives);negative=sum(negatives)/len(negatives)
            trials.append(dict(threshold=threshold,positiveTop1=positive,noMatchAccuracy=negative,recallAt5=sum(recalls)/len(recalls),balancedObjective=(positive+negative)/2))
        selected=max(trials,key=lambda t:(t['balancedObjective'],t['recallAt5'],t['threshold']))
        result=dict(mode='CALIBRATION_ONLY',measuredAt=datetime.now(timezone.utc).isoformat(),definitionSha256=data['definitionSha256'],
                    corpusSha256=hashlib.sha256(args.manifest.read_bytes()).hexdigest(),indexVersion=index['contentSha256'],model=model,
                    policy=data['splitLimitations'],selected=selected,trials=trials,samples=samples,testQueriesEncoded=0)
        args.calibration.write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf8');print(json.dumps(selected));return
    calibration=json.loads(args.calibration.read_text(encoding='utf8'))
    if calibration['definitionSha256']!=data['definitionSha256'] or calibration['indexVersion']!=index['contentSha256']:raise ValueError('Calibration/index/corpus mismatch')
    threshold=calibration['selected']['threshold'];rows=[]
    # One explicitly excluded catalog warmup. No catalog-file query enters test metrics.
    warm=next(r for r in data['images'] if r['role']=='catalog');request_image(args.url,ROOT/warm['path'],{'size':5})
    for row in data['images']:
        if row['role']!='test':continue
        start=time.perf_counter();response=request_image(args.url,ROOT/row['path'],{'size':5});http_ms=(time.perf_counter()-start)*1000
        if response['total'] is not None or response['indexVersion']!=index['contentSha256'] or response['matchBasis']!='VISUALLY_SIMILAR_PRODUCTS':raise ValueError('Image API did not use the expected index contract')
        keys=[product_to_model[str(item['productId'])] for item in response['items']]
        # Audit that the HTTP retrieval applies the calibrated threshold; independent direct encode timing follows.
        for item in response['items']:
            if item['similarity']<threshold-1e-7 or item['configurationEvidence']:raise ValueError('Invalid similarity/evidence')
        start=time.perf_counter();encoded=encode(args.encoder_url,ROOT/row['path']);encoder_ms=(time.perf_counter()-start)*1000
        expected_keys=[key for key,score,pid in ranking(encoded['vector']) if score>=threshold][:5]
        if keys!=expected_keys:raise ValueError(('HTTP threshold/ranking differs from frozen configuration',row['id'],keys,expected_keys))
        rows.append(dict(id=row['id'],expected=row['model'],derived='operation' in row,base=row.get('base'),limitation=row.get('limitation'),
                         referenceSkuOptions=['DEMO-PHOTO-'+row['model']+'-'+suffix for suffix in ['A','B']] if row['model'] else [],
                         returnedModels=keys,returnedSkus=[[v['sku'] for v in item['variants']] for item in response['items']],
                         similarities=[item['similarity'] for item in response['items']],httpLatencyMs=http_ms,encoderHttpLatencyMs=encoder_ms,
                         **metrics(keys,row['model'],5)))
        print(row['id'],keys,round(http_ms),flush=True)
    def summarize(selected):
        positive=[r for r in selected if r['expected']];negative=[r for r in selected if not r['expected']]
        result={key:statistics.mean(r[key] for r in positive) if positive else None for key in ['precisionAtK','recallAtK','mrr','ndcgAtK']}
        return dict(result,queries=len(selected),positives=len(positive),negatives=len(negative),noMatchAccuracy=statistics.mean(r['noMatchCorrect'] for r in negative) if negative else None,
                    httpLatency=latency([r['httpLatencyMs'] for r in selected]),encoderHttpLatency=latency([r['encoderHttpLatencyMs'] for r in selected]))
    import psutil
    processor=platform.processor()
    if platform.system()=='Windows':
        import winreg
        with winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE,r'HARDWARE\DESCRIPTION\System\CentralProcessor\0') as key:processor=winreg.QueryValueEx(key,'ProcessorNameString')[0]
    result=dict(version='SD11_IMAGE_V1',measuredAt=datetime.now(timezone.utc).isoformat(),definitionSha256=data['definitionSha256'],corpusSha256=hashlib.sha256(args.manifest.read_bytes()).hexdigest(),
                calibrationSha256=hashlib.sha256(args.calibration.read_bytes()).hexdigest(),indexSha256=hashlib.sha256(args.index.read_bytes()).hexdigest(),indexVersion=index['contentSha256'],catalogSnapshot=payload['catalogSnapshot'],model=model,
                config=dict(minCosine=threshold,k=5,candidateLimit=100,metricUnit='Product model, grouped before paging',repeats=1),
                machine=dict(os=platform.platform(),cpu=processor,physicalCores=psutil.cpu_count(logical=False),logicalCores=psutil.cpu_count(),memoryGiB=psutil.virtual_memory().total/1024**3),
                corpus=dict(realCatalogAssets=7,modelProducts=5,simulatedSkus=10,calibrationQueries=7,testQueries=len(rows),source='Commons explicitly licensed photographs; older query-only licenses never imported into catalog'),
                judgmentPolicy=data['judgmentPolicy'],splitLimitations=data['splitLimitations'],
                aggregate=summarize(rows),distinctSourceFiles=summarize([r for r in rows if not r['derived']]),derivedQueries=summarize([r for r in rows if r['derived']]),rows=rows)
    args.output.write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf8')


if __name__=='__main__':main()
