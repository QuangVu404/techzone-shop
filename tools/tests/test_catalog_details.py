from pathlib import Path
import importlib.util,tempfile,unittest,json,hashlib,shutil
from unittest.mock import patch

ROOT=Path(__file__).resolve().parents[2]
spec=importlib.util.spec_from_file_location('catalog_details',ROOT/'tools/startup/catalog_details.py')
details=importlib.util.module_from_spec(spec);spec.loader.exec_module(details)

class CatalogDetailsTest(unittest.TestCase):
    def test_extracts_only_explicit_facts_not_marketing_or_upstream_verification(self):
        specs=details.supplements(dict(name='Phone 99MP 120Hz',verified=True,msrp_usd=999,raw_price='999',
            cameras=[dict(type='main',raw='8MP'),dict(type='selfie',mp=2)],
            display=dict(ppi=250),connectivity=dict(nfc=False),dimensions=dict(width_mm=75)))
        self.assertIn(dict(key='CAMERA_REAR',value='8MP',unit=None),specs)
        self.assertIn(dict(key='NFC',value='Không',unit=None),specs)
        self.assertIn(dict(key='WIDTH',value='75',unit='MM'),specs)
        self.assertFalse(any(s['key'] in ('RAM','STORAGE','PRICE','VERIFIED','REFRESH_RATE') for s in specs))
    def test_empty_source_is_not_filled_with_guesses(self):
        self.assertEqual(details.supplements(dict(name='Gaming 4K 240Hz 32GB laptop')),[])
    def test_nested_fields_are_not_lost_and_measurement_modes_remain_distinct(self):
        values=details.supplements(dict(display=dict(panel='IPS / Touchscreen',refresh_hz=60),
            connectivity=dict(wlan='Wi-Fi 4',network='2G, 3G'),features=dict(hdr_level='DisplayHDR 400')))
        by_key={s['key']:s for s in values}
        self.assertEqual(by_key['DISPLAY_PANEL_DESCRIPTION']['value'],'IPS / Touchscreen')
        self.assertEqual(by_key['REFRESH_RATE']['value'],'60')
        self.assertEqual(by_key['WIFI']['value'],'Wi-Fi 4')
        self.assertEqual(by_key['HDR_STANDARD']['value'],'DisplayHDR 400')
    def test_reviewed_manufacturer_facts_keep_the_exact_source_and_qualifications(self):
        items=json.loads((ROOT/'data/catalog/techapi-products-v1-snapshot.json').read_text('utf8'))['items']
        researched=details.research_facts(ROOT,items)
        facts=[s for group in researched.values() for s in group]
        self.assertEqual(len(facts),196)
        self.assertTrue(all(s['source'].startswith('https://') for s in facts))
        self.assertTrue(any(s['key']=='WEIGHT_MIN' for s in facts))
        self.assertFalse(any('verified' in s for s in facts))
        manifest_v2=json.loads((ROOT/'data/demo/research-image-rights-v2.json').read_text('utf8'))
        receipt_v2=json.loads((ROOT/'data/demo/catalog-images/DELL_E2210.receipt.json').read_text('utf8'))
        self.assertEqual(manifest_v2['collectedAt'],receipt_v2['downloadedAt'])
        self.assertEqual(manifest_v2['images'][0]['expectedSha256'],receipt_v2['sha256'])
        self.assertEqual(hashlib.sha256((ROOT/'data/demo/catalog-images/DELL_E2210.jpg').read_bytes()).hexdigest(),receipt_v2['sha256'])
        payload=details.payload(ROOT);corrections=[p['correction'] for p in payload if p['correction']]
        self.assertEqual({c['peripheralType'] for c in corrections},{'PrivacyFilter','MonitorArm'})
        sql=details.sql_for(payload)
        self.assertIn('Research correction conflicts with an edited or verified fact',sql)
        self.assertIn('a.technical_spec_id=s.technical_spec_id',sql)
    def test_research_rejects_tampering_wrong_model_arbitrary_source_and_price(self):
        original=json.loads((ROOT/details.RESEARCH_PATH).read_text('utf8'))
        items=json.loads((ROOT/'data/catalog/techapi-products-v1-snapshot.json').read_text('utf8'))['items']
        mutations=[lambda d:d['facts'][0].update(expectedSku='OTHER-SKU'),
                   lambda d:d['facts'][0].update(expectedModelSlug='other-model'),
                   lambda d:d['facts'][0].update(key='PRICE'),
                   lambda d:d['facts'][0].update(value='1e9999'),
                   lambda d:d['facts'][0].update(unit='KG'),
                   lambda d:d['sources'][0].update(url='https://unreviewed.example/'),
                   lambda d:d['facts'].append(dict(d['facts'][0]))]
        with tempfile.TemporaryDirectory() as temporary:
            root=Path(temporary);path=root/details.RESEARCH_PATH;path.parent.mkdir(parents=True)
            approval=root/'data/demo/techapi-approval.json';approval.parent.mkdir(parents=True)
            shutil.copyfile(ROOT/'data/demo/techapi-approval.json',approval)
            path.write_text('{}',encoding='utf8')
            with self.assertRaisesRegex(ValueError,'checksum'):details.research_facts(root,items)
            for mutate in mutations:
                document=json.loads(json.dumps(original));mutate(document);raw=json.dumps(document).encode()
                path.write_bytes(raw)
                with self.subTest(mutation=mutations.index(mutate)),patch.object(details,'RESEARCH_HASH',hashlib.sha256(raw).hexdigest()):
                    with self.assertRaises(ValueError):details.research_facts(root,items)
    def test_pinned_source_and_safe_matching_are_required(self):
        items=details.payload(ROOT);self.assertEqual(len(items),400)
        sql=details.sql_for([dict(source_item_key="a'quote",source_url='https://example.test',specs=[])])
        self.assertIn("a''quote",sql)
        self.assertIn("IS DISTINCT FROM 'DEMO'",sql)
        self.assertIn('AND cp.source_url=i.source_url',sql)
        self.assertIn(details.SOURCE_HASH,sql)
        self.assertIn('WHERE NOT EXISTS',sql)
        with tempfile.TemporaryDirectory() as directory:
            path=Path(directory)/'data/catalog';path.mkdir(parents=True)
            (path/'techapi-products-v1-snapshot.json').write_text('{}')
            with self.assertRaisesRegex(ValueError,'pinned snapshot'):details.payload(Path(directory))

if __name__=='__main__':unittest.main()
