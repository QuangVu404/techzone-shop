"""Assert the declared complete demonstration specification set through the live API."""
from pathlib import Path
import argparse,json,urllib.request
from decimal import Decimal,InvalidOperation
from urllib.parse import urlencode
from startup import catalog_specifications

ROOT=Path(__file__).resolve().parents[1]


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--settings',type=Path,default=ROOT/'out/demo/settings.json')
    parser.add_argument('--evidence-dir',type=Path,required=True)
    parser.add_argument('--filters',action='store_true',help='Also compare hard filters, price sorts and pagination with the live catalog snapshot')
    args=parser.parse_args();e=args.evidence_dir.resolve()
    if not e.is_relative_to(ROOT/'out/reports') or e.exists():raise ValueError('Use a new evidence directory')
    cfg=json.loads(args.settings.read_text('utf8'));base='http://127.0.0.1:'+str(int(cfg['http']))
    def get(path):
        with urllib.request.urlopen(base+path,timeout=30) as response:return json.load(response)
    assert get('/api/storefront/config')['deploymentMode']=='demo'
    variants=[]
    for page in range(10):
        batch=get('/api/products?sort=price_asc&size=100&page='+str(page))['items'];variants+=batch
        if len(batch)<100:break
    by_sku={v['sku']:v for v in variants};document=catalog_specifications.payload(ROOT)
    assert len(variants)==len(by_sku)==len(document['items'])==214
    rows=[];new_count=0
    for item in document['items']:
        v=by_sku[item['sku']];specs={s['key']:s for s in v['specifications']}
        assert v['product']['name']==item['expectedProductName']
        missing=[k for k in item['requiredKeys'] if not specs.get(k,{}).get('value','').strip()]
        assert not missing,(item['sku'],missing)
        for s in item['specifications']:
            actual=specs[s['key']]
            assert all(actual[k]==s[k] for k in ('value','unit','source')),(item['sku'],s['key'])
            assert actual['verified'] is False,'Completion must not create manufacturer verification'
            new_count+=1
        for k in item['attributes']:
            assert v['product']['attributes'].get(k), (item['sku'],k)
        rows.append(dict(sku=item['sku'],variantId=v['variantId'],requiredFields=len(item['requiredKeys']),
                         missingFields=missing,newFields=len(item['specifications']),status='PASS'))
    e.mkdir(parents=True)
    result=dict(status='PASS',variants=214,products=len({v['product']['productId'] for v in variants}),
                completionFields=new_count,missingRequiredFields=0,verificationUnchanged=True,
                manifestSha256=catalog_specifications.MANIFEST_SHA256,items=rows)
    (e/'results.json').write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf8')
    if args.filters:
        available={}
        for pid in {v['product']['productId'] for v in variants}:
            for row in get('/api/products/'+str(pid))['availability']:available[row['variantId']]=row['sellableQuantity']
        cases=[]
        for category in sorted({v['product']['category'] for v in variants}):cases.append(dict(category=category))
        for brand in sorted({v['product']['brand'] for v in variants}):cases.append(dict(brand=brand))
        prices=sorted(Decimal(str(v['effectivePrice'])) for v in variants)
        for offset in (0,len(prices)//4,len(prices)//2,len(prices)-1):
            value=str(prices[offset]);cases.extend([dict(minPrice=value,maxPrice=value),dict(minPrice=value),dict(maxPrice=value)])
        cases.extend([dict(ramMin='16 GB'),dict(ramMin='32 GB',storageMin='1 TB'),dict(storageMin='512 GB'),
                      dict(inStock='true'),dict(inStock='false'),dict(category='Computer',ramMin='16 GB',storageMin='512 GB',inStock='true'),
                      dict(category='Smartphone',maxPrice='20000000',spec='PANEL_TYPE=OLED'),
                      dict(spec=['PANEL_TYPE=IPS','REFRESH_RATE=60']),dict(brand='brand-that-is-not-in-the-catalog')])
        def capacity(value):
            return Decimal(value.split()[0])*(1000 if value.upper().endswith('TB') else 1)
        def eligible(v,filters):
            specs={s['key']:s for s in v['specifications']};price=Decimal(str(v['effectivePrice']))
            for key,value in filters.items():
                if key in ('category','brand') and v['product'][key].casefold()!=value.casefold():return False
                if key=='minPrice' and price<Decimal(value):return False
                if key=='maxPrice' and price>Decimal(value):return False
                if key=='inStock' and value=='true' and available[v['variantId']]<=0:return False
                if key in ('ramMin','storageMin'):
                    s=specs.get('RAM' if key=='ramMin' else 'STORAGE')
                    try:
                        if not s or s['unit']!='GB' or Decimal(s['value'])<capacity(value):return False
                    except InvalidOperation:return False
                if key=='spec':
                    for expression in value if isinstance(value,list) else [value]:
                        k,wanted=expression.split('=',1)
                        if specs.get(k,{}).get('value','').casefold()!=wanted.casefold():return False
            return True
        checked=[]
        for filters in cases:
            expected=[v for v in variants if eligible(v,filters)]
            for sort in ('price_asc','price_desc'):
                wanted=sorted(expected,key=lambda v:((1 if sort=='price_asc' else -1)*Decimal(str(v['effectivePrice'])),v['variantId']))
                actual=[];page=0
                while True:
                    response=get('/api/products?'+urlencode(dict(filters,sort=sort,size=7,page=page),doseq=True))
                    assert response['total']==len(wanted),(filters,sort,response['total'],len(wanted))
                    actual.extend(v['variantId'] for v in response['items'])
                    if len(response['items'])<7:break
                    page+=1
                assert actual==[v['variantId'] for v in wanted],(filters,sort,actual)
                checked.append(dict(filters=filters,sort=sort,total=len(wanted),pages=page+1,status='PASS'))
        (e/'filters.json').write_text(json.dumps(dict(status='PASS',cases=checked,catalogSku=214),ensure_ascii=False,indent=2),encoding='utf8')
        print('PASS',len(checked),'filter/sort/page combinations against all214SKU')
    print('PASS 214 SKU; all declared specifications/subtype fields present; new values do not create verification')


if __name__=='__main__':main()
