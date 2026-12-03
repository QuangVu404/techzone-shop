"""Acquire frozen web-photo sources for the local academic catalog, without a review step.

Source references are not a declaration of a reuse license. Every image retains its
origin, acquisition receipt and checksum; representative photographs are explicit.
The Java importer restricts AUTO_WEB_IMAGE_IMPORT/SOURCE-REFERENCE to DEMO.
"""
from pathlib import Path
import argparse,concurrent.futures,datetime,hashlib,io,ipaddress,json,os,socket,threading,urllib.parse,urllib.request,urllib.error
from PIL import Image,ImageOps

ROOT=Path(__file__).resolve().parents[2]
MAX_BYTES=24*1024*1024
_locks={};_guard=threading.Lock();_blocked=set()
UA='TechZoneCatalogImages/1.0 (local academic product reference; source retained)'
def sha(data):return hashlib.sha256(data).hexdigest()
def now():return datetime.datetime.now(datetime.timezone.utc).isoformat()
def save(path,value):
    path.parent.mkdir(parents=True,exist_ok=True);temp=path.with_suffix(path.suffix+'.tmp')
    temp.write_text(json.dumps(value,ensure_ascii=False,indent=2)+'\n',encoding='utf8');temp.replace(path)
def public_url(url):
    p=urllib.parse.urlsplit(url)
    if p.scheme!='https' or not p.hostname or p.username or p.password or p.port not in (None,443):raise ValueError('Only public HTTPS image sources are supported')
    addresses=socket.getaddrinfo(p.hostname,443,type=socket.SOCK_STREAM)
    if not addresses or any(not ipaddress.ip_address(row[4][0]).is_global for row in addresses):raise ValueError('Private/local image source rejected')
    return urllib.parse.urlunsplit((p.scheme,p.netloc,urllib.parse.quote(urllib.parse.unquote(p.path),safe='/:@!$&\'()*+,;=-._~'),p.query,''))
class Redirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self,req,fp,code,msg,headers,newurl):return super().redirect_request(req,fp,code,msg,headers,public_url(newurl))
def raster(data):
    if not data or len(data)>MAX_BYTES:raise ValueError('Empty or oversized image response')
    with Image.open(io.BytesIO(data)) as source:
        if source.width<120 or source.height<90 or source.width*source.height>40_000_000:raise ValueError('Image dimensions are unsuitable for a product photo')
        if source.format not in ('JPEG','PNG','WEBP','AVIF'):raise ValueError('Unsupported downloaded image format')
        picture=ImageOps.exif_transpose(source)
        if picture.mode in ('RGBA','LA') or 'transparency' in picture.info:
            rgba=picture.convert('RGBA');background=Image.new('RGBA',rgba.size,'white');background.alpha_composite(rgba);picture=background.convert('RGB')
        else:picture=picture.convert('RGB')
        picture.thumbnail((960,960));output=io.BytesIO();picture.save(output,'JPEG',quality=92)
        return output.getvalue(),picture.width,picture.height
def acquire(candidate,destination):
    url=public_url(candidate['imageUrl']);key=sha(url.encode())
    with _guard:lock=_locks.setdefault(key,threading.Lock())
    with lock:
        receipt=destination/(key+'.receipt.json')
        if receipt.exists():
            cached=json.loads(receipt.read_text('utf8'));file=destination/cached['file']
            if not file.is_file() or sha(file.read_bytes())!=cached['sha256']:raise ValueError('Cached catalog photo is missing/corrupt; restore it before replay')
            return cached
        host=urllib.parse.urlsplit(url).hostname
        with _guard:
            if host in _blocked:raise ValueError('Image host stopped after rate limiting')
        request=urllib.request.Request(url,headers={'User-Agent':UA,'Accept':'image/avif,image/webp,image/png,image/jpeg'})
        try:
            with urllib.request.build_opener(Redirect()).open(request,timeout=30) as response:
                raw=response.read(MAX_BYTES+1);final=public_url(response.geturl())
        except urllib.error.HTTPError as error:
            if error.code==429:
                with _guard:_blocked.add(host)
            raise
        data,width,height=raster(raw);digest=sha(data);file=destination/(digest+'.jpg')
        if not file.exists():
            temp=destination/(key+'.part');temp.write_bytes(data);temp.replace(file)
        record=dict(downloadedUrl=url,finalUrl=final,sourceBytesSha256=sha(raw),sha256=digest,file=file.name,width=width,height=height,acquiredAt=now(),
                    transform='EXIF orientation; alpha composited on white; <=960px; JPEG quality92',pillowVersion=Image.__version__,sourceUrl=candidate['sourceUrl'],sourceTitle=candidate['title'])
        save(receipt,record);return record
def build(definition,destination):
    destination.mkdir(parents=True,exist_ok=True)
    def one(target):
        failures=[]
        for candidate in target['candidates']:
            try:return dict(target=target,candidate=candidate,receipt=acquire(candidate,destination))
            except (OSError,ValueError,Image.DecompressionBombError) as error:failures.append(dict(url=candidate['imageUrl'],error=str(error)))
        return dict(target=target,failures=failures)
    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:results=list(pool.map(one,definition['targets']))
    complete=[r for r in results if 'receipt' in r];failed=[r for r in results if 'receipt' not in r]
    images={}
    for row in complete:
        t,c,r=row['target'],row['candidate'],row['receipt'];digest=r['sha256']
        attribution='Nguồn ảnh: '+urllib.parse.urlsplit(c['sourceUrl']).hostname
        if digest not in images:
            images[digest]=dict(sourceItemKey='WEB_'+digest[:32],resourceLocation='file:/catalog/demo/web-images/'+r['file'],expectedSha256=digest,
                sourceUrl=c['sourceUrl'],licenseCode='SOURCE-REFERENCE',licenseUrl=c['sourceUrl'],attribution=attribution[:1900],
                rightsEvidence=json.dumps(dict(acquisition='AUTOMATIC_DEMO',noIndependentRightsReview=True,representative=bool(t.get('representative')),matchScope=t.get('matchScope','MODEL_OR_SERIES'),
                    receipt='web-images/'+sha(r['downloadedUrl'].encode())+'.receipt.json',sourceBytesSha256=r['sourceBytesSha256'],acquiredAt=r['acquiredAt'],configurationEvidence=False,
                    transform=r['transform']),ensure_ascii=False,separators=(',',':')),bindings=[])
        binding=dict(targetSku=t['sku'],scope='PRODUCT')
        if binding not in images[digest]['bindings']:images[digest]['bindings'].append(binding)
    collected=max((r['receipt']['acquiredAt'] for r in complete),default=now())
    manifest=dict(schemaVersion='1',sourceKey='TECHZONE_WEB_IMAGES_V1',collectedAt=collected,purpose='SYNTHETIC_TEST',
                  reviewedBy='AUTO_WEB_IMAGE_IMPORT',reviewedAt=collected,images=list(images.values()))
    return manifest,results,failed
def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--sources',type=Path,default=ROOT/'data/demo/web-image-sources.json')
    p.add_argument('--output',type=Path,default=ROOT/'data/demo/web-image-manifest.json');p.add_argument('--report',type=Path,required=True)
    args=p.parse_args();report=args.report.resolve()
    if not report.is_relative_to(ROOT/'out'):p.error('Report must be under out/')
    definition=json.loads(args.sources.read_text('utf8'))
    manifest,rows,failed=build(definition,ROOT/'data/demo/web-images')
    save(report,dict(status='INCOMPLETE' if failed else 'COMPLETE',sourceDefinitionSha256=sha(args.sources.read_bytes()),
                     models=len(rows),acquired=len(rows)-len(failed),uniqueRasters=len(manifest['images']),results=rows))
    # A partial catalog must never silently replace the last complete startup manifest.
    if failed:
        print('INCOMPLETE:',len(rows)-len(failed),'/',len(rows),'models; previous manifest preserved',flush=True);return 2
    save(args.output,manifest);print('COMPLETE:',len(rows),'models,',len(manifest['images']),'rasters; automatic DEMO manifest published',flush=True);return 0
if __name__=='__main__':raise SystemExit(main())
