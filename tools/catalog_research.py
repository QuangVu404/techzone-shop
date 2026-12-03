"""Read-only research of the existing pinned catalogue; never imports or approves data.

Refresh fetches the same 400 paths (not a new sample). Image discovery only retrieves
Commons metadata, stops immediately on rate limiting, and never downloads rasters.
Reviewed observations are applied separately by startup/catalog_details.py.
"""
from pathlib import Path
import argparse,concurrent.futures,datetime,hashlib,json,re,time,urllib.error,urllib.parse,urllib.request

ROOT=Path(__file__).resolve().parents[1]
AGENT='TechZoneCatalogResearch/1.0 (academic catalogue; source/model and rights review)'


def request_json(url):
    request=urllib.request.Request(url,headers={'User-Agent':AGENT,'Accept':'application/json'})
    with urllib.request.urlopen(request,timeout=35) as response:
        raw=response.read(2*1024*1024+1)
        if len(raw)>2*1024*1024:raise ValueError('Source document exceeds 2 MiB')
        return json.loads(raw),raw


def now():return datetime.datetime.now(datetime.timezone.utc).isoformat()


def save(path,value):path.write_text(json.dumps(value,ensure_ascii=False,indent=2)+'\n',encoding='utf8')


def refresh(output,revision):
    if not re.fullmatch(r'[a-zA-Z0-9_.-]+',revision):raise ValueError('Invalid revision')
    commit,_=request_json('https://api.github.com/repos/GetTechAPI/TechAPI/commits/'+revision)
    pinned=commit['sha']
    if not re.fullmatch('[a-f0-9]{40}',pinned):raise ValueError('Expected immutable commit SHA')
    snapshot=json.loads((ROOT/'data/catalog/techapi-products-v1-snapshot.json').read_text('utf8'))
    cache=output/'records';cache.mkdir()
    def fetch(item):
        path=item['repositoryPath']
        if not path.startswith('data/') or '..' in path or '\\' in path:raise ValueError('Invalid repository path')
        url='https://raw.githubusercontent.com/GetTechAPI/TechAPI/'+pinned+'/'+path
        try:
            record,raw=request_json(url);(cache/(item['sourceItemKey']+'.json')).write_bytes(raw)
            changes={key:dict(old=item['record'].get(key),new=record.get(key))
                     for key in record.keys()|item['record'].keys() if record.get(key)!=item['record'].get(key)}
            return dict(sourceItemKey=item['sourceItemKey'],url=url,status='OK',sha256=hashlib.sha256(raw).hexdigest(),changes=changes)
        except (OSError,ValueError) as error:return dict(sourceItemKey=item['sourceItemKey'],url=url,status='ERROR',error=str(error))
    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:rows=list(pool.map(fetch,snapshot['items']))
    save(output/'refresh.json',dict(collectedAt=now(),revision=pinned,records=rows,automaticImport=False))
    print('Fetched',sum(r['status']=='OK' for r in rows),'/',len(rows),'at',pinned,flush=True)
    return 0 if all(r['status']=='OK' for r in rows) else 2


def discover(queries,fetch=request_json,delay=3.0):
    rows=[]
    for index,query in enumerate(queries):
        params=dict(action='query',format='json',generator='search',gsrsearch=query,gsrnamespace=6,
                    gsrlimit=3,prop='imageinfo|revisions',rvprop='ids',iiprop='url|extmetadata|sha1|timestamp',iiurlwidth=960)
        url='https://commons.wikimedia.org/w/api.php?'+urllib.parse.urlencode(params)
        try:
            result,_=fetch(url)
            rows.append(dict(query=query,status='OK',pages=list(result.get('query',{}).get('pages',{}).values())))
        except urllib.error.HTTPError as error:
            rows.append(dict(query=query,status='RATE_LIMITED' if error.code==429 else 'HTTP_ERROR',httpStatus=error.code,
                             retryAfter=error.headers.get('Retry-After') if error.headers else None))
            if error.code==429:
                rows.extend(dict(query=q,status='NOT_ATTEMPTED_RATE_LIMIT') for q in queries[index+1:])
                break
        except (OSError,ValueError) as error:rows.append(dict(query=query,status='ERROR',error=str(error)))
        if index<len(queries)-1:time.sleep(delay)
    return rows


def main():
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('action',choices=['refresh','discover-images'])
    parser.add_argument('--output',type=Path,required=True);parser.add_argument('--revision',default='develop')
    parser.add_argument('--queries',type=Path,help='UTF-8 JSON list of manually chosen exact-model Commons queries')
    args=parser.parse_args();output=args.output.resolve()
    if not any(output.is_relative_to(ROOT/path) for path in ('out','out/reports')) or output.exists():
        raise ValueError('Use a NEW output directory under out or out/reports; never overwrite historical evidence')
    output.mkdir(parents=True)
    if args.action=='refresh':return refresh(output,args.revision)
    if not args.queries:raise ValueError('--queries is required')
    queries=json.loads(args.queries.read_text('utf8'))
    if not isinstance(queries,list) or not queries or any(not isinstance(q,str) or not q.strip() or len(q)>250 for q in queries):raise ValueError('Invalid queries')
    rows=discover(queries);save(output/'commons-metadata.json',dict(collectedAt=now(),queries=rows,rasterDownloaded=False,automaticallyApproved=False))
    print('Metadata queries:',len(rows),'successful:',sum(r['status']=='OK' for r in rows),flush=True)
    return 0 if all(r['status']=='OK' for r in rows) else 2


if __name__=='__main__':raise SystemExit(main())
