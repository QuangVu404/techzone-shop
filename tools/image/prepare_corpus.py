"""Acquire only the explicit licensed Commons allowlist, preserve rights and create a DEMO-only approval."""
import hashlib
import html
import io
import json
import re
import urllib.parse
import urllib.request
from datetime import datetime,timezone
from pathlib import Path
from PIL import Image,ImageOps,ImageEnhance

ROOT=Path(__file__).resolve().parents[2]
UA="TechZoneResearch/1.0 (local academic image retrieval evaluation; explicit licensed-file allowlist)"


def sha(data):return hashlib.sha256(data).hexdigest()
def plain(text):return html.unescape(re.sub('<[^>]+>','',text)).strip()
def read(url,limit):
    with urllib.request.urlopen(urllib.request.Request(url,headers={'User-Agent':UA}),timeout=60) as response:
        data=response.read(limit+1)
    if len(data)>limit:raise ValueError('Source exceeds acquisition limit')
    return data


def main():
    definition_path=ROOT/'docs/evaluation/image-corpus-definition-v1.json'
    definition=json.loads(definition_path.read_text(encoding='utf8'))
    frozen=ROOT/'docs/evaluation/image-corpus-v1.json'
    if frozen.exists():
        previous=json.loads(frozen.read_text(encoding='utf8'))
        if previous['definitionSha256']!=sha(definition_path.read_bytes()):
            raise ValueError('Frozen definition changed: create/review a new corpus version, do not overwrite v1')
        for image in previous['images']:
            file=ROOT/image['path']
            if not file.is_file() or sha(file.read_bytes())!=image['sha256']:
                raise ValueError('Frozen raster missing/changed; restore the supplied version or review a new version')
        print('Verified frozen corpus; no images, labels, timestamps or manifests overwritten')
        return
    destination=ROOT/'docs/evaluation/image-assets-v1';destination.mkdir(exist_ok=True)
    out=ROOT/'out/image-corpus';out.mkdir(exist_ok=True)
    metadata_file=destination/'commons-metadata.json'
    if not metadata_file.exists():
        titles='|'.join(row['title'] for row in definition['assets'])
        url='https://commons.wikimedia.org/w/api.php?'+urllib.parse.urlencode(dict(action='query',format='json',titles=titles,prop='imageinfo|revisions',rvprop='ids',iiprop='url|extmetadata|sha1|timestamp',iiurlwidth=960))
        metadata_file.write_bytes(read(url,4*1024*1024))
    metadata=json.loads(metadata_file.read_text(encoding='utf8'))
    pages={row['title']:row for row in metadata['query']['pages'].values()}
    now=datetime.now(timezone.utc).isoformat();records=[]
    allowed={'CC BY-SA 4.0':('CC-BY-SA-4.0','https://creativecommons.org/licenses/by-sa/4.0/'),
             'CC0':('CC0-1.0','https://creativecommons.org/publicdomain/zero/1.0/'),
             'CC BY-SA 3.0':('CC-BY-SA-3.0','https://creativecommons.org/licenses/by-sa/3.0/'),
             'CC BY 2.0':('CC-BY-2.0','https://creativecommons.org/licenses/by/2.0/')}
    for row in definition['assets']:
        page=pages[row['title']];info=page['imageinfo'][0];extra=info['extmetadata']
        license_name=extra['LicenseShortName']['value'];code,license_url=allowed[license_name]
        if row['role']=='catalog' and code not in {'CC-BY-SA-4.0','CC0-1.0'}:raise ValueError('Catalog rights outside reviewed pipeline policy')
        source_page='https://commons.wikimedia.org/wiki/'+urllib.parse.quote(row['title'].replace(' ','_'),safe=':()')
        revision=page['revisions'][0]['revid'];author=plain(extra['Artist']['value'])
        path=destination/(row['id']+'.jpg');receipt=destination/(row['id']+'.receipt.json')
        if not path.exists():
            source_url=info.get('thumburl',info['url'])
            data=read(source_url,24*1024*1024)
            Image.MAX_IMAGE_PIXELS=80_000_000
            with Image.open(io.BytesIO(data)) as image:
                image=ImageOps.exif_transpose(image).convert('RGB');image.thumbnail((960,960))
                image.save(path,'JPEG',quality=92)
            receipt.write_text(json.dumps(dict(downloadedUrl=source_url,sourceBytesSha256=sha(data),upstreamSha1=info['sha1'],pageRevision=revision,acquiredAt=now),ensure_ascii=False,indent=2),encoding='utf8')
        with Image.open(path) as image:width,height=image.size
        records.append(dict(row,path=path.relative_to(ROOT).as_posix(),sha256=sha(path.read_bytes()),width=width,height=height,
                            sourceUrl=source_page,licenseCode=code,licenseUrl=license_url,attribution=author+'; '+row['title']+'; '+code,
                            sourcePageRevision=revision,rightsEvidence=f'Commons page oldid={revision}; declared own-work author/license in imageinfo extmetadata; see commons-metadata.json. Acquired allowed thumbnail, EXIF orientation applied, resized <=960px, JPEG re-encoded; no configuration inferred.',
                            acquisition=json.loads(receipt.read_text(encoding='utf8'))))
        print(row['id'],code,flush=True)
    by_id={r['id']:r for r in records}
    for row in definition['augmentations']:
        base=by_id[row['base']];path=destination/(row['id']+'.jpg')
        with Image.open(ROOT/base['path']) as image:
            op=row['operation']
            if op.startswith('brightness_'):image=ImageEnhance.Brightness(image).enhance(float(op.split('_')[1]))
            elif op=='center_crop_0.85':
                w,h=image.size;image=image.crop((int(w*.075),int(h*.075),int(w*.925),int(h*.925)))
            elif op=='rotate_12_white_border':image=image.rotate(12,expand=True,fillcolor='white')
            elif op=='blue_border':image=ImageOps.expand(image,border=100,fill='#647fa0')
            else:raise ValueError(op)
            image.save(path,'JPEG',quality=92);width,height=image.size
        records.append(dict(row,path=path.relative_to(ROOT).as_posix(),sha256=sha(path.read_bytes()),width=width,height=height,
                            sourceUrl=base['sourceUrl'],licenseCode=base['licenseCode'],licenseUrl=base['licenseUrl'],attribution=base['attribution'],
                            rightsEvidence=base['rightsEvidence']+' Derived evaluation transform: '+row['operation'],baseSha256=base['sha256']))
    manifest=dict(version=definition['version'],definitionSha256=sha(definition_path.read_bytes()),createdAt=now,annotation=definition['annotation'],judgmentPolicy=definition['judgmentPolicy'],splitLimitations=definition['splitLimitations'],models=definition['models'],images=records)
    (ROOT/'docs/evaluation/image-corpus-v1.json').write_text(json.dumps(manifest,ensure_ascii=False,indent=2),encoding='utf8')
    # Real photograph/model identities, explicitly simulated configurations/commerce for a separate demo database.
    items=[]
    for model in definition['models']:
        for suffix,ram,storage in [('A',8,256),('B',16,512)]:
            sku='DEMO-PHOTO-'+model['key']+'-'+suffix
            items.append(dict(sourceItemKey=sku.lower(),brand=model['brand'],productName=model['brand']+' '+model['name'],model=model['name'],sku=sku,
                              category=model['category'],variantName='SIMULATED '+suffix,description='Photo-model demo only. RAM/STORAGE, SKU, prices and warranty are SYNTHETIC_TEST simulation, not observed from the photograph or verified hardware. No inventory or compatibility.',
                              sourceUrl='https://commons.wikimedia.org/',imageUrls=[],specifications=[dict(key='RAM',value=str(ram),unit='GB'),dict(key='STORAGE',value=str(storage),unit='GB')]))
    feed=dict(schemaVersion='1',sourceKey='TECHZONE_FIXTURE_V1',collectedAt=now,items=items)
    feed_bytes=(json.dumps(feed,ensure_ascii=False,indent=2)+'\n').encode('utf8')
    (out/'photo-demo-feed.json').write_bytes(feed_bytes)
    approvals=[dict(sourceItemKey=i['sourceItemKey'],approved=True,assignedSku=i['sku'],price=10000000+n*100000,salePrice=None,warrantyMonths=12,active=True) for n,i in enumerate(items)]
    (out/'photo-demo-approval.json').write_text(json.dumps(dict(sourceKey=feed['sourceKey'],contentHash=sha(feed_bytes),purpose='SYNTHETIC_TEST',reviewedBy=None,reviewedAt=None,approvals=approvals),indent=2),encoding='utf8')
    rights_images=[]
    for record in records:
        if record['role']!='catalog':continue
        rights_images.append(dict(sourceItemKey=record['id'],resourceLocation=(ROOT/record['path']).as_uri(),expectedSha256=record['sha256'],sourceUrl=record['sourceUrl'],licenseCode=record['licenseCode'],licenseUrl=record['licenseUrl'],attribution=record['attribution'],rightsEvidence=record['rightsEvidence'],bindings=[dict(targetSku='DEMO-PHOTO-'+record['model']+'-A',scope='PRODUCT')]))
    rights=dict(schemaVersion='1',sourceKey='COMMONS_PRODUCT_PHOTOS_V1',collectedAt=now,purpose='SYNTHETIC_TEST',reviewedBy='image-demo-rights-reviewer',reviewedAt=datetime.now(timezone.utc).isoformat(),images=rights_images)
    (out/'photo-rights-manifest.json').write_text(json.dumps(rights,ensure_ascii=False,indent=2),encoding='utf8')
    print('Prepared',len(records),'licensed images;',len(rights_images),'catalog assets; demo manifests only in',out)


if __name__=='__main__':main()
