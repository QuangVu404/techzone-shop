"""Add source-backed descriptive facts to the dedicated DEMO catalog, without reimport.

The original immutable snapshot, normalized identities, price/stock and verification
are preserved. Missing supplemental fields only; every match must retain the pinned
source hash/item URL. This deliberately does not manufacture values from names/images.
"""
import hashlib,json,re
from decimal import Decimal,InvalidOperation
from urllib.parse import urlsplit

SOURCE_HASH='b04c1fdbcb61587871d290ae32aef7b917580115ae17c1dc020aca525fd7f72f'
VERSION='catalog-details-v4'
RESEARCH_PATH='data/catalog/research/product-facts-v1.json'
# Filled after reviewing the complete manifest; never adopt a downloaded file implicitly.
RESEARCH_HASH='9d6f76b68eef8e4a3c148cdb8ca698c5177a3580a4be87533fd3157dcb8b8ea3'
IMAGE_REPAIR_HASH='4d31fe000671f08f5adb45b0174840ea91d33501e11a6181ba2d1c6fac1602cc'
RESEARCH_KEYS={'WEIGHT','WEIGHT_MIN','WEIGHT_RANGE','WEIGHT_NOTE','REFRESH_RATE','PANEL_TYPE',
               'RESPONSE_TIME','RESPONSE_TIME_NOTE','PORTS','CAMERA_FRONT','SUPPORTED_SCREEN_SIZE',
               'SUPPORTED_ASPECT_RATIO','VESA_MOUNT'}
RESEARCH_HOSTS={'www.asus.com','rog.asus.com','dlcdnwebimgs.asus.com','dlcdnets.asus.com','support.apple.com',
                'www.acer.com','store.acer.com','www.aopen.com','www.benq.com','zowie.benq.com',
                'www.dell.com','dl.dell.com','www.gigabyte.com','www.msi.com','www.lg.com',
                'media.us.lg.com','solutions.lg.com','ap.aoc.com','i.dell.com','psrefstuff.lenovo.com',
                'psref.lenovo.com','www.kensington.com','customer.kensington.com','saas.aoc.com',
                'storage-asset.msi.com','de-store.msi.com','media.elotouch.com','h20195.www2.hp.com'}


def supplements(record):
    result=[]
    def add(key,value,unit=None):
        if value is None or value=='' or isinstance(value,(dict,list)):return
        text=('Có' if value else 'Không') if isinstance(value,bool) else str(value).strip()
        if text and len(text)<=255:result.append(dict(key=key,value=text,unit=unit))
    def scalar_list(value):
        return ', '.join(str(v) for v in value if isinstance(v,(str,int,float))) if isinstance(value,list) else value
    for field,key,unit in [
        ('os_version','OS_VERSION',None),('ppi','DISPLAY_PPI','PPI'),('hdr','HDR',None),('curvature','CURVATURE',None),
        ('charging_wired_w','CHARGING_WIRED','W'),('charging_wireless_w','CHARGING_WIRELESS','W'),('ip_rating','IP_RATING',None)]:
        add(key,record.get(field),unit)
    if not any(s['key']=='DISPLAY_PPI' for s in result):add('DISPLAY_PPI',record.get('display',{}).get('ppi'),'PPI')
    for field,key in [('model_numbers','MODEL_NUMBER'),('codenames','CODENAME')]:add(key,scalar_list(record.get(field)))
    for field,key in [('height_mm','HEIGHT'),('width_mm','WIDTH'),('depth_mm','THICKNESS')]:
        add(key,record.get('dimensions',{}).get(field),'MM')
    for field,key in [('adaptive_sync','ADAPTIVE_SYNC'),('speakers','SPEAKERS'),('vesa_mount','VESA_MOUNT')]:
        add(key,record.get('features',{}).get(field))
    for field,key in [('nfc','NFC'),('gps','GPS'),('audio_jack','AUDIO_JACK')]:add(key,record.get('connectivity',{}).get(field))
    for field,key in [('network_technology','NETWORK_TECHNOLOGY'),('platform_cpu','CPU_ARCHITECTURE')]:
        add(key,record.get('raw_gsmarena',{}).get(field))
    display=record.get('display',{})
    add('DISPLAY_PANEL_DESCRIPTION',display.get('panel'))
    if record.get('refresh_hz') is None:add('REFRESH_RATE',display.get('refresh_hz'),'HZ')
    if record.get('connectivity',{}).get('wifi') is None:add('WIFI',record.get('connectivity',{}).get('wlan'))
    if not any(s['key']=='NETWORK_TECHNOLOGY' for s in result):
        add('NETWORK_TECHNOLOGY',record.get('connectivity',{}).get('network'))
    add('HDR_STANDARD',record.get('features',{}).get('hdr_level'))
    cameras={}
    for camera in record.get('cameras',[]):
        key={'main':'CAMERA_REAR','selfie':'CAMERA_FRONT'}.get(camera.get('type'))
        if not key:continue
        text=camera.get('raw') or (str(camera['mp'])+' MP' if camera.get('mp') is not None else None)
        if text:cameras.setdefault(key,[]).append(text)
    for key,values in cameras.items():add(key,', '.join(dict.fromkeys(values)))
    return result


def research_facts(root,items):
    raw=(root/RESEARCH_PATH).read_bytes()
    if hashlib.sha256(raw).hexdigest()!=RESEARCH_HASH:raise ValueError('Research manifest checksum requires explicit review')
    document=json.loads(raw)
    if document.get('schemaVersion')!=1 or document.get('sourceKey')!='TECHZONE_WEB_RESEARCH_V1' or document.get('baseSnapshotSha256')!=SOURCE_HASH:
        raise ValueError('Research manifest identity/snapshot mismatch')
    sources={s['id']:s for s in document['sources']}
    if len(sources)!=len(document['sources']):raise ValueError('Duplicate research source')
    approved=json.loads((root/'data/demo/techapi-approval.json').read_text('utf8'))
    if approved.get('purpose')!='SYNTHETIC_TEST' or approved.get('contentHash')!=SOURCE_HASH:raise ValueError('Research requires the original DEMO approval')
    sku_by_item={a['sourceItemKey']:a['assignedSku'] for a in approved['approvals'] if a.get('approved')}
    by_item={i['sourceItemKey']:i for i in items};seen=set();result={}
    for fact in document['facts']:
        item=by_item.get(fact['sourceItemKey']);key=fact['key'];value=fact['value'];source=sources.get(fact['sourceId'])
        if item is None or fact['expectedSku']!=sku_by_item.get(fact['sourceItemKey']) or fact['expectedModelSlug']!=item['record'].get('base_model_slug'):
            raise ValueError('Research SKU/model identity mismatch')
        if key not in RESEARCH_KEYS or not isinstance(value,str) or not value.strip() or len(value)>255 or not fact.get('modelMatch','').strip():
            raise ValueError('Invalid researched fact or model match')
        if source is None:raise ValueError('Missing research source')
        parsed=urlsplit(source['url'])
        if parsed.scheme!='https' or parsed.hostname not in RESEARCH_HOSTS or parsed.username or parsed.password or len(source['url'])>255:
            raise ValueError('Unapproved research source URL')
        expected_unit={'WEIGHT':'G','WEIGHT_MIN':'G','REFRESH_RATE':'HZ','RESPONSE_TIME':'MS'}.get(key)
        if fact.get('unit')!=expected_unit:raise ValueError('Research unit mismatch')
        if expected_unit:
            try:
                number=Decimal(value)
                if not number.is_finite() or not 0<number<1000000 or not re.fullmatch(r'\d+(?:\.\d{1,6})?',value):raise ValueError('Research numeric value outside domain')
            except InvalidOperation as error:raise ValueError('Research numeric value invalid') from error
        identity=(fact['sourceItemKey'],key)
        if identity in seen:raise ValueError('Duplicate researched fact key')
        seen.add(identity)
        result.setdefault(fact['sourceItemKey'],[]).append(dict(key=key,value=value,unit=fact.get('unit'),source=source['url']))
    return result


def payload(root):
    path=root/'data/catalog/techapi-products-v1-snapshot.json'
    raw=path.read_bytes()
    if hashlib.sha256(raw).hexdigest()!=SOURCE_HASH:raise ValueError('Detail enrichment requires the reviewed pinned snapshot; no implicit adoption')
    snapshot=json.loads(raw)
    researched=research_facts(root,snapshot['items'])
    research_document=json.loads((root/RESEARCH_PATH).read_text('utf8'))
    corrections={c['sourceItemKey']:c for c in research_document.get('corrections',[])}
    for item_key,correction in corrections.items():
        if (item_key not in researched or correction['peripheralType'] not in ('PrivacyFilter','MonitorArm')
            or correction['expectedPeripheralType']!='Monitor'
            or any(s['key'] not in {'DISPLAY_SIZE','DISPLAY_RESOLUTION','DISPLAY_PPI','ASPECT_RATIO'} for s in correction['retract'])):
            raise ValueError('Unreviewed peripheral correction')
    approved=json.loads((root/'data/demo/techapi-approval.json').read_text('utf8'))
    skus={a['sourceItemKey']:a['assignedSku'] for a in approved['approvals'] if a.get('approved')}
    return [dict(source_item_key=item['sourceItemKey'],source_url=item['recordUrl'],
                 expected_sku=skus.get(item['sourceItemKey']),expected_model=item['record'].get('base_model_slug'),
                 research_manifest_hash=RESEARCH_HASH if item['sourceItemKey'] in researched else None,
                 correction=corrections.get(item['sourceItemKey']),
                 specs=supplements(item['record'])+researched.get(item['sourceItemKey'],[]))
            for item in snapshot['items']]


def sql_for(items):
    literal=json.dumps(items,ensure_ascii=False).replace("'","''")
    return """BEGIN;
DO $$ BEGIN
 IF (select environment from catalog_environment where singleton) IS DISTINCT FROM 'DEMO'
 THEN RAISE EXCEPTION 'Catalog details require an isolated DEMO database'; END IF;
END $$;
CREATE TEMP TABLE detail_input ON COMMIT DROP AS
 SELECT * FROM jsonb_to_recordset('"""+literal+"""'::jsonb)
 AS x(source_item_key text,source_url text,expected_sku text,expected_model text,research_manifest_hash text,correction jsonb,specs jsonb);
CREATE TEMP TABLE detail_targets ON COMMIT DROP AS
 SELECT cp.variant_id,v.product_id,i.specs,i.research_manifest_hash,i.correction FROM detail_input i
 JOIN catalog_variant_provenance cp ON cp.source_key='TECHAPI_CC_BY_SA_V1'
   AND cp.source_item_key=i.source_item_key AND cp.source_url=i.source_url
 JOIN catalog_import_batch b ON b.batch_id=cp.last_batch_id AND b.content_hash='"""+SOURCE_HASH+"""'
 JOIN product_variant v ON v.variant_id=cp.variant_id AND (i.expected_sku IS NULL OR v.sku=i.expected_sku)
 WHERE i.expected_model IS NULL OR cp.source_metadata::jsonb->>'base_model_slug'=i.expected_model;
SELECT v.variant_id FROM product_variant v JOIN detail_targets t USING(variant_id) ORDER BY v.variant_id FOR UPDATE OF v;
-- Retractions are an explicit, pinned review decision for two incorrectly typed accessories.
-- A verified, edited, shared or otherwise unexpected row requires a new review instead.
DO $$ BEGIN
 IF EXISTS(SELECT 1 FROM detail_targets t LEFT JOIN peripheral p USING(product_id) WHERE t.correction IS NOT NULL
  AND (p.product_id IS NULL OR p.peripheral_type IS NULL
       OR p.peripheral_type NOT IN (t.correction->>'expectedPeripheralType',t.correction->>'peripheralType')
       OR (SELECT count(*) FROM product_variant v WHERE v.product_id=t.product_id)<>1))
 THEN RAISE EXCEPTION 'Research correction subtype is no longer the reviewed single-variant model'; END IF;
 IF EXISTS(SELECT 1 FROM detail_targets t JOIN technical_spec s USING(variant_id)
  CROSS JOIN LATERAL jsonb_to_recordset(t.correction->'retract') r(key text,value text,unit text)
  WHERE s.spec_key=r.key AND (s.spec_value<>r.value OR s.unit IS DISTINCT FROM r.unit OR s.source IS DISTINCT FROM 'TECHAPI_CC_BY_SA_V1'
   OR s.verified_at IS NOT NULL OR EXISTS(SELECT 1 FROM technical_spec_verification a WHERE a.technical_spec_id=s.technical_spec_id)))
 THEN RAISE EXCEPTION 'Research correction conflicts with an edited or verified fact'; END IF;
END $$;
INSERT INTO technical_spec(technical_spec_id,spec_key,spec_value,unit,source,verified_at,variant_id)
 SELECT nextval('techzone_id_seq'),s.key,s.value,s.unit,coalesce(s.source,'TECHAPI_CC_BY_SA_V1'),NULL,t.variant_id
 FROM detail_targets t CROSS JOIN LATERAL jsonb_to_recordset(t.specs) AS s(key text,value text,unit text,source text)
 WHERE NOT EXISTS(SELECT 1 FROM jsonb_array_elements(t.correction->'retract') r WHERE r->>'key'=s.key)
 AND NOT EXISTS(SELECT 1 FROM technical_spec old WHERE old.variant_id=t.variant_id AND upper(old.spec_key)=s.key);
DELETE FROM technical_spec s USING detail_targets t
 WHERE s.variant_id=t.variant_id AND EXISTS(SELECT 1 FROM jsonb_array_elements(t.correction->'retract') r WHERE r->>'key'=s.spec_key);
UPDATE peripheral p SET peripheral_type=t.correction->>'peripheralType' FROM detail_targets t
 WHERE p.product_id=t.product_id AND t.correction IS NOT NULL;
UPDATE product p SET description=t.correction->>'description' FROM detail_targets t
 JOIN catalog_variant_provenance cp ON cp.variant_id=t.variant_id AND cp.source_key='TECHAPI_CC_BY_SA_V1'
 WHERE p.product_id=t.product_id AND t.correction IS NOT NULL
 AND cp.source_metadata::jsonb->>'researchCorrectionHash' IS DISTINCT FROM t.research_manifest_hash;
UPDATE product_variant v SET variant_name=t.correction->>'variantName' FROM detail_targets t
 JOIN catalog_variant_provenance cp ON cp.variant_id=t.variant_id AND cp.source_key='TECHAPI_CC_BY_SA_V1'
 WHERE v.variant_id=t.variant_id AND t.correction IS NOT NULL
 AND cp.source_metadata::jsonb->>'researchCorrectionHash' IS DISTINCT FROM t.research_manifest_hash;
WITH known_os AS (
 SELECT t.product_id,min(s.spec_value) AS value FROM detail_targets t JOIN technical_spec s USING(variant_id)
 WHERE s.spec_key='OS' AND btrim(s.spec_value)<>'' GROUP BY t.product_id HAVING count(DISTINCT s.spec_value)=1
)
UPDATE smartphone p SET operating_system_family=o.value FROM known_os o
 WHERE p.product_id=o.product_id AND p.operating_system_family IS NULL AND length(o.value)<=100;
WITH known_ip AS (
 SELECT t.product_id,min(s.spec_value) AS value FROM detail_targets t JOIN technical_spec s USING(variant_id)
 WHERE s.spec_key='IP_RATING' AND btrim(s.spec_value)<>'' GROUP BY t.product_id HAVING count(DISTINCT s.spec_value)=1
)
UPDATE smartphone p SET ip_rating=i.value FROM known_ip i WHERE p.product_id=i.product_id AND p.ip_rating IS NULL;
WITH known_ports AS (
 SELECT t.product_id,min(s.spec_value) AS value FROM detail_targets t JOIN technical_spec s USING(variant_id)
 WHERE s.spec_key='PORTS' AND btrim(s.spec_value)<>'' GROUP BY t.product_id HAVING count(DISTINCT s.spec_value)=1
)
UPDATE peripheral p SET connection_types=array_to_json(regexp_split_to_array(ports.value,',\\s*'))::text
 FROM known_ports ports WHERE p.product_id=ports.product_id AND p.connection_types IS NULL;
WITH descriptions AS (
 SELECT p.product_id, left(p.product_name || '. ' ||
   coalesce((SELECT string_agg(x.label || ': ' || s.spec_value || coalesce(' '||x.unit,''), '; ' ORDER BY x.position) || '.'
     FROM (VALUES ('CPU','Bộ xử lý',NULL::text,1),('SOC','Chipset',NULL,2),('RAM','RAM','GB',3),
       ('STORAGE','Lưu trữ','GB',4),('DISPLAY_SIZE','Màn hình','inch',5),('DISPLAY_RESOLUTION','Độ phân giải',NULL,6),
       ('PANEL_TYPE','Tấm nền',NULL,7),('REFRESH_RATE','Tần số quét','Hz',8),('OS','Hệ điều hành',NULL,9),
       ('BATTERY','Pin','mAh',10),('CONNECTOR','Kết nối',NULL,11)) AS x(key,label,unit,position)
     JOIN technical_spec s ON s.variant_id=t.variant_id AND s.spec_key=x.key),p.brand_name),2000) AS description
 FROM detail_targets t JOIN product p USING(product_id)
 WHERE (SELECT count(*) FROM product_variant v WHERE v.product_id=p.product_id)=1
)
UPDATE product p SET description=d.description FROM descriptions d
 WHERE p.product_id=d.product_id AND p.description LIKE 'Data from TechAPI:%';
UPDATE product p SET description=p.product_name || ' có nhiều phiên bản cấu hình. Chọn phiên bản để xem thông số và giá tương ứng.'
 WHERE p.description LIKE 'Photo-model demo only.%' AND EXISTS(
 SELECT 1 FROM product_variant v JOIN catalog_variant_provenance cp USING(variant_id)
 WHERE v.product_id=p.product_id AND cp.source_key='TECHZONE_FIXTURE_V1');
UPDATE product_variant v SET variant_name=(SELECT string_agg(s.spec_value || ' ' || coalesce(s.unit,'') ||
 case when s.spec_key='RAM' then ' RAM' else '' end,' / ' ORDER BY case when s.spec_key='RAM' then 1 else 2 end)
 FROM technical_spec s WHERE s.variant_id=v.variant_id AND s.spec_key IN ('RAM','STORAGE'))
 WHERE v.variant_name LIKE 'SIMULATED %' AND EXISTS(
 SELECT 1 FROM catalog_variant_provenance cp WHERE cp.variant_id=v.variant_id AND cp.source_key='TECHZONE_FIXTURE_V1');
UPDATE catalog_variant_provenance cp SET source_metadata=(coalesce(cp.source_metadata::jsonb,'{}'::jsonb)
 || jsonb_build_object('detailEnrichmentVersion','"""+VERSION+"""','detailEnrichmentSourceHash','"""+SOURCE_HASH+"""')
 || case when t.research_manifest_hash IS NULL then '{}'::jsonb else jsonb_build_object('researchManifestSha256',t.research_manifest_hash) end
 || case when t.correction IS NULL then '{}'::jsonb else jsonb_build_object('researchCorrection',t.correction,'researchCorrectionHash',t.research_manifest_hash) end)::text
 FROM detail_targets t WHERE cp.variant_id=t.variant_id AND cp.source_key='TECHAPI_CC_BY_SA_V1'
 AND (cp.source_metadata::jsonb->>'detailEnrichmentVersion' IS DISTINCT FROM '"""+VERSION+"""'
 OR (t.research_manifest_hash IS NOT NULL AND cp.source_metadata::jsonb->>'researchManifestSha256' IS DISTINCT FROM t.research_manifest_hash));
SELECT json_build_object('version','"""+VERSION+"""','matchedVariants',(select count(*) from detail_targets),
 'supplementalSpecs',(select count(*) from technical_spec s join detail_targets t using(variant_id)
 where exists(select 1 from jsonb_array_elements(t.specs) x where x->>'key'=s.spec_key)));
COMMIT;"""


def enrich(main,root):
    result=main.sql(sql_for(payload(root)))
    print('Catalog details: source-backed enrichment applied (existing stock/orders/verification retained)',flush=True)
    for name,journal_name in [('catalog-image-rights-v1.json','detail-images.json'),
                              ('research-image-rights-v1.json','research-images.json'),
                              ('research-image-rights-v2.json','research-images-v2.json'),
                              ('web-image-manifest.json','web-images.json')]:
        manifest=root/'data/demo'/name
        digest=hashlib.sha256(manifest.read_bytes()).hexdigest()
        journal=main.config_path.parent/journal_name
        if not journal.exists() or json.loads(journal.read_text('utf8')).get('manifestSha256')!=digest:
            main.dc('run','--rm','--no-deps','app','--techzone.catalog.command=import-licensed-images',
                '--techzone.catalog.image-manifest=file:/catalog/demo/'+name,name='detail-image-import-'+name)
            journal.write_text(json.dumps(dict(manifestSha256=digest)),encoding='utf8')
        else:print('Catalog detail images: CURRENT '+name,flush=True)
    repair_raw=(root/'data/catalog/research/image-timestamp-correction.json').read_bytes()
    if hashlib.sha256(repair_raw).hexdigest()!=IMAGE_REPAIR_HASH:raise ValueError('Image timestamp correction requires explicit review')
    repair=json.loads(repair_raw)
    # Explicit evidence for the one new image affected by this run's intermediate
    # manifest. Existing valid image records and all technical timestamps are untouched.
    def quote(value):return "'"+str(value).replace("'","''")+"'"
    main.sql("""BEGIN; DO $$ BEGIN IF (select environment from catalog_environment where singleton)
      IS DISTINCT FROM 'DEMO' THEN RAISE EXCEPTION 'Image timestamp correction requires DEMO'; END IF; END $$;
      UPDATE catalog_image_asset SET collected_at="""+quote(repair['collectedAt'])+"""::timestamptz AT TIME ZONE 'UTC'
      WHERE source_key="""+quote(repair['sourceKey'])+' AND source_item_key='+quote(repair['sourceItemKey'])+
      ' AND content_sha256='+quote(repair['contentSha256'])+' AND manifest_hash='+quote(repair['oldManifestHash'])+
      ' AND collected_at=('+quote(repair['oldCollectedAt'])+"::timestamptz AT TIME ZONE 'UTC'); COMMIT;")
    from startup.catalog_specifications import complete
    complete(main,root)
    return result
