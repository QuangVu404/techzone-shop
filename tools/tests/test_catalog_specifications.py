"""Configuration completion cannot overwrite truth, authorize sales or create evidence."""
from pathlib import Path
import copy,hashlib,importlib.util,json,tempfile,unittest
from unittest.mock import patch

ROOT=Path(__file__).resolve().parents[2]
spec=importlib.util.spec_from_file_location('completion',ROOT/'tools/startup/catalog_specifications.py')
completion=importlib.util.module_from_spec(spec);spec.loader.exec_module(completion)


class SpecificationCompletionTest(unittest.TestCase):
    def test_pinned_manifest_covers_the_214_skus_and_records_each_origin(self):
        document=completion.payload(ROOT)
        self.assertEqual(len(document['items']),214)
        self.assertEqual(sum(len(i['specifications']) for i in document['items']),1276)
        self.assertEqual({s['origin'] for i in document['items'] for s in i['specifications']},
                         {'CONFIGURED_FOR_DEMO','MANUFACTURER_MODEL_OBSERVATION'})
        self.assertTrue(all(i['expectedIdentity'] for i in document['items']))
        self.assertTrue(all(not any(s['key'] in {'PRICE','STOCK','VERIFIED','COMPATIBILITY'} for s in i['specifications']) for i in document['items']))

    def test_tampering_requires_a_new_review(self):
        with tempfile.TemporaryDirectory() as directory:
            root=Path(directory);p=root/completion.MANIFEST;p.parent.mkdir(parents=True);p.write_text('{}')
            with self.assertRaisesRegex(ValueError,'checksum'):completion.payload(root)

    def test_even_repinned_bad_values_sources_and_verification_are_rejected(self):
        base=completion.payload(ROOT)
        mutations=[lambda d:d.update(environment='PRODUCTION'),
                   lambda d:d['items'].append(copy.deepcopy(d['items'][0])),
                   lambda d:d['items'][0]['specifications'][0].update(value=' '),
                   lambda d:d['items'][0]['specifications'][0].update(key='PRICE'),
                   lambda d:d['items'][0]['specifications'][0].update(verified=True),
                   lambda d:d['items'][0]['specifications'][0].update(source='https://manufacturer.example/'),
                   lambda d:d['items'][0]['specifications'][0].update(key='WEIGHT',value='1e9999',unit='G'),
                   lambda d:d['items'][0]['specifications'][0].update(key='WEIGHT',value='NaN',unit='G')]
        with tempfile.TemporaryDirectory() as directory:
            root=Path(directory);p=root/completion.MANIFEST;p.parent.mkdir(parents=True)
            for mutate in mutations:
                d=copy.deepcopy(base);mutate(d);raw=json.dumps(d).encode();p.write_bytes(raw)
                with self.subTest(mutation=mutations.index(mutate)),patch.object(completion,'MANIFEST_SHA256',hashlib.sha256(raw).hexdigest()):
                    with self.assertRaises(ValueError):completion.payload(root)

    def test_write_is_demo_guarded_additive_unverified_and_identity_locked(self):
        sql=completion.sql_for(completion.payload(ROOT))
        for required in ["IS DISTINCT FROM 'DEMO'",'FOR UPDATE OF v','identity drift','source snapshot drift',
                         'NOT EXISTS(SELECT 1 FROM technical_spec old','NULL,t.variant_id','Incomplete or empty required configuration']:
            self.assertIn(required,sql)
        for table in ('sales_order','payment','inventory_balance','stock_reservation','compatibility_rule','technical_spec_verification'):
            self.assertNotRegex(sql,r'(?i)(?:update|insert into|delete from)\s+'+table+r'\b')
        self.assertNotIn('SET verified_at',sql)


if __name__=='__main__':unittest.main()
