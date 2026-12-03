"""Pinned, additive configuration completion for the owned academic DEMO only.

Author-selected configurations remain distinct from manufacturer observations in
the manifest. Neither origin creates verification, attestation or compatibility.
"""
import hashlib,json,re
from decimal import Decimal,InvalidOperation

MANIFEST='data/demo/specifications-v1.json'
MANIFEST_SHA256='a07c65e619746fa93c210c818a197e7dcf49ef3d8f9c575ffd72b5f8918cccb3'
SOURCE='TECHZONE_CONFIGURATION_V1'
CATALOG_HASH='b04c1fdbcb61587871d290ae32aef7b917580115ae17c1dc020aca525fd7f72f'
PHOTO_HASH='894a67a4ab554765ce59d46682d275f0a7686061e29cfa36352a7ea1c3524e0a'
NUMERIC={'RAM':'GB','STORAGE':'GB','DISPLAY_SIZE':'INCH','REFRESH_RATE':'HZ','RESPONSE_TIME':'MS',
         'WEIGHT':'G','CHARGING_WIRED':'W','POWER_DELIVERY':'W','MAX_LOAD':'KG','HEIGHT':'MM','WIDTH':'MM','THICKNESS':'MM'}
ATTRS={'computerType','formFactor','operatingSystemFamily','biometricMethods','ipRating','peripheralType','connectionTypes','accessoryType','materials'}
OBSERVATION_URLS={'https://support.apple.com/en-us/111831','https://support.apple.com/en-us/111867'}


def payload(root):
    raw=(root/MANIFEST).read_bytes()
    if hashlib.sha256(raw).hexdigest()!=MANIFEST_SHA256:raise ValueError('Specification manifest checksum requires explicit review')
    document=json.loads(raw)
    if (document.get('schemaVersion')!=1 or document.get('purpose')!='SYNTHETIC_TEST'
        or document.get('environment')!='DEMO' or document.get('sourceKey')!=SOURCE):
        raise ValueError('Specification completion requires the explicit DEMO manifest')
    keys=set().union(*(set(v) for v in document['requirements'].values()))
    seen=set()
    for item in document['items']:
        if item['sku'] in seen or not item['expectedIdentity']:raise ValueError('Duplicate SKU or missing configuration identity')
        seen.add(item['sku'])
        if item['expectedCategory'] not in ('Computer','Smartphone','Peripheral','MobileAccessory'):raise ValueError('Invalid subtype')
        for key in ('expectedProductName','expectedBrand','sku'):
            if not isinstance(item[key],str) or not item[key].strip() or len(item[key])>255:raise ValueError('Invalid SKU identity')
        if not set(item['attributes'])<=ATTRS or not set(item['requiredKeys'])<=keys:raise ValueError('Invalid configuration attributes')
        for value in item['attributes'].values():
            values=value if isinstance(value,list) else [value]
            if not values or any(not isinstance(v,str) or not v.strip() or len(v)>255 for v in values):raise ValueError('Invalid subtype value')
        spec_keys=set()
        for spec in item['specifications']:
            if set(spec)!={'key','value','unit','source','origin'}:raise ValueError('Only technical values, no verification or commerce fields')
            key=spec['key'];value=spec['value']
            if key not in keys or key in spec_keys or not isinstance(value,str) or not value.strip() or len(value)>255:
                raise ValueError('Invalid or duplicate technical field')
            spec_keys.add(key)
            if spec['origin']=='CONFIGURED_FOR_DEMO':
                if spec['source']!=SOURCE:raise ValueError('Configuration cannot impersonate a manufacturer source')
            elif spec['origin']=='MANUFACTURER_MODEL_OBSERVATION':
                if spec['source'] not in OBSERVATION_URLS:raise ValueError('Unreviewed observation URL')
            else:raise ValueError('Unreviewed specification origin')
            unit=NUMERIC.get(key)
            if key=='BATTERY':unit='WH' if item['expectedCategory']=='Computer' else 'MAH'
            if spec['unit']!=unit:raise ValueError('Specification unit mismatch')
            if unit:
                try:
                    number=Decimal(value)
                    if not number.is_finite() or not 0<number<1000000 or not re.fullmatch(r'\d+(?:\.\d{1,6})?',value):raise ValueError('Numeric specification outside domain')
                except InvalidOperation as error:raise ValueError('Invalid numeric specification') from error
    if len(seen)!=214:raise ValueError('Completion must bind the reviewed 214 active SKUs')
    return document


def sql_for(document):
    literal=json.dumps(document['items'],ensure_ascii=False).replace("'","''")
    return """BEGIN;
DO $$ BEGIN IF (select environment from catalog_environment where singleton) IS DISTINCT FROM 'DEMO'
 THEN RAISE EXCEPTION 'Specification completion requires an isolated DEMO database'; END IF; END $$;
CREATE TEMP TABLE configuration_input ON COMMIT DROP AS
 SELECT * FROM jsonb_to_recordset('"""+literal+"""'::jsonb) AS x(sku text,"expectedProductName" text,"expectedBrand" text,
 "expectedCategory" text,"expectedIdentity" jsonb,attributes jsonb,"requiredKeys" jsonb,specifications jsonb);
CREATE TEMP TABLE configuration_targets ON COMMIT DROP AS
 SELECT v.variant_id,v.product_id,i.* FROM configuration_input i JOIN product_variant v USING(sku)
 JOIN product p USING(product_id) WHERE p.is_active AND p.product_name=i."expectedProductName"
 AND p.brand_name=i."expectedBrand" AND p.category=i."expectedCategory";
SELECT v.variant_id FROM product_variant v JOIN configuration_targets t USING(variant_id) ORDER BY v.variant_id FOR UPDATE OF v;
DO $$ BEGIN
 IF (select count(*) from configuration_targets)<>(select count(*) from configuration_input)
 THEN RAISE EXCEPTION 'Specification SKU/product identity drift'; END IF;
 IF EXISTS(SELECT 1 FROM configuration_targets t WHERE t.sku LIKE 'TZ-TA-%' AND NOT EXISTS(
  SELECT 1 FROM catalog_variant_provenance cp JOIN catalog_import_batch b ON b.batch_id=cp.last_batch_id
  WHERE cp.variant_id=t.variant_id AND cp.source_key='TECHAPI_CC_BY_SA_V1' AND b.content_hash='"""+CATALOG_HASH+"""'))
 THEN RAISE EXCEPTION 'Specification completion source snapshot drift'; END IF;
 IF EXISTS(SELECT 1 FROM configuration_targets t WHERE t.sku LIKE 'DEMO-PHOTO-%' AND NOT EXISTS(
  SELECT 1 FROM catalog_variant_provenance cp JOIN catalog_import_batch b ON b.batch_id=cp.last_batch_id
  WHERE cp.variant_id=t.variant_id AND cp.source_key='TECHZONE_FIXTURE_V1' AND b.content_hash='"""+PHOTO_HASH+"""'))
 THEN RAISE EXCEPTION 'Specification completion photo configuration drift'; END IF;
 IF EXISTS(SELECT 1 FROM configuration_targets t CROSS JOIN LATERAL jsonb_each_text(t."expectedIdentity") i
  WHERE NOT EXISTS(SELECT 1 FROM technical_spec s WHERE s.variant_id=t.variant_id AND s.spec_key=i.key AND s.spec_value=i.value))
 THEN RAISE EXCEPTION 'Specification model/configuration identity drift'; END IF;
 IF EXISTS(SELECT 1 FROM configuration_targets t CROSS JOIN LATERAL jsonb_to_recordset(t.specifications) f(key text,value text,unit text,source text)
  JOIN technical_spec s ON s.variant_id=t.variant_id AND upper(s.spec_key)=f.key
  WHERE s.source='"""+SOURCE+"""' AND (s.spec_value IS DISTINCT FROM f.value OR s.unit IS DISTINCT FROM f.unit))
 THEN RAISE EXCEPTION 'Existing author configuration changed; require explicit review'; END IF;
END $$;
INSERT INTO technical_spec(technical_spec_id,spec_key,spec_value,unit,source,verified_at,variant_id)
 SELECT nextval('techzone_id_seq'),f.key,f.value,f.unit,f.source,NULL,t.variant_id FROM configuration_targets t
 CROSS JOIN LATERAL jsonb_to_recordset(t.specifications) f(key text,value text,unit text,source text)
 WHERE NOT EXISTS(SELECT 1 FROM technical_spec old WHERE old.variant_id=t.variant_id AND upper(old.spec_key)=f.key);
UPDATE computer c SET computer_type=case when c.computer_type='Computer' AND t.sku LIKE 'DEMO-PHOTO-%'
 THEN t.attributes->>'computerType' ELSE coalesce(nullif(c.computer_type,''),t.attributes->>'computerType') END,
 form_factor=coalesce(nullif(c.form_factor,''),t.attributes->>'formFactor')
 FROM configuration_targets t WHERE c.product_id=t.product_id;
UPDATE smartphone s SET operating_system_family=coalesce(nullif(s.operating_system_family,''),t.attributes->>'operatingSystemFamily'),
 form_factor=coalesce(nullif(s.form_factor,''),t.attributes->>'formFactor'),
 biometric_methods=coalesce(nullif(s.biometric_methods,''),(t.attributes->'biometricMethods')::text),
 ip_rating=coalesce(nullif(s.ip_rating,''),t.attributes->>'ipRating') FROM configuration_targets t WHERE s.product_id=t.product_id;
UPDATE peripheral p SET peripheral_type=coalesce(nullif(p.peripheral_type,''),t.attributes->>'peripheralType'),
 connection_types=coalesce(nullif(p.connection_types,''),(t.attributes->'connectionTypes')::text)
 FROM configuration_targets t WHERE p.product_id=t.product_id;
UPDATE mobile_accessory a SET accessory_type=coalesce(nullif(a.accessory_type,''),t.attributes->>'accessoryType'),
 materials=coalesce(nullif(a.materials,''),(t.attributes->'materials')::text) FROM configuration_targets t WHERE a.product_id=t.product_id;
DO $$ BEGIN IF EXISTS(SELECT 1 FROM configuration_targets t CROSS JOIN LATERAL jsonb_array_elements_text(t."requiredKeys") k
 WHERE NOT EXISTS(SELECT 1 FROM technical_spec s WHERE s.variant_id=t.variant_id AND upper(s.spec_key)=k AND btrim(s.spec_value)<>''))
 THEN RAISE EXCEPTION 'Incomplete or empty required configuration; rollback'; END IF; END $$;
UPDATE catalog_variant_provenance cp SET source_metadata=(coalesce(cp.source_metadata::jsonb,'{}') ||
 jsonb_build_object('configurationCompletionVersion','catalog-specifications-v1','configurationCompletionHash','"""+MANIFEST_SHA256+"""'))::text
 FROM configuration_targets t WHERE cp.variant_id=t.variant_id AND cp.source_metadata::jsonb->>'configurationCompletionHash' IS DISTINCT FROM '"""+MANIFEST_SHA256+"""';
SELECT json_build_object('completedVariants',(select count(*) from configuration_targets),'configurationHash','"""+MANIFEST_SHA256+"""');
COMMIT;"""


def complete(main,root):
    result=main.sql(sql_for(payload(root)))
    print('Catalog specifications: complete configuration checked for 214 active SKUs',flush=True)
    return result
